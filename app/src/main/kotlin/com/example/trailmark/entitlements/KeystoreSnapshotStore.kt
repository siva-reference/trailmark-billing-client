package com.example.trailmark.entitlements

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import com.example.trailmark.entitlements.cache.SnapshotStore
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.first

/**
 * AES-256-GCM with a key that never leaves the Android Keystore. The file name is
 * bound in as associated data, so a ciphertext copied from another file won't decrypt.
 */
class KeystoreAead(private val alias: String, private val associatedData: ByteArray) {
    /** The IV, then the ciphertext with its tag. The Keystore picks a fresh IV each time. */
    fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(associatedData)
        return cipher.iv + cipher.doFinal(plaintext)
    }

    /** Throws [GeneralSecurityException] if the key, the file name or a byte is wrong. */
    fun decrypt(blob: ByteArray): ByteArray {
        if (blob.size < IV_BYTES + TAG_BITS / 8) throw GeneralSecurityException("Too short")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES))
        cipher.updateAAD(associatedData)
        return cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
    }

    @Synchronized
    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(spec) }.generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/**
 * A DataStore serializer that stores only ciphertext. An empty array means
 * "nothing stored".
 */
class EncryptedBytesSerializer(private val aead: KeystoreAead) : Serializer<ByteArray> {
    override val defaultValue: ByteArray = ByteArray(0)

    override suspend fun readFrom(input: InputStream): ByteArray {
        val blob = input.readBytes()
        if (blob.isEmpty()) return defaultValue
        return try {
            aead.decrypt(blob)
        } catch (e: GeneralSecurityException) {
            // A lost key (a restored backup, a cleared Keystore) or a damaged file.
            throw CorruptionException("Entitlement cache can't be decrypted", e)
        }
    }

    override suspend fun writeTo(t: ByteArray, output: OutputStream) {
        if (t.isNotEmpty()) output.write(aead.encrypt(t))
        output.flush()
    }
}

/** Create exactly one per process: DataStore allows one instance per file. */
class KeystoreSnapshotStore(context: Context) : SnapshotStore {
    private val dataStore: DataStore<ByteArray> = DataStoreFactory.create(
        serializer = EncryptedBytesSerializer(
            KeystoreAead(KEY_ALIAS, FILE_NAME.encodeToByteArray())),
        // Unreadable means empty: the user is free tier until the next server response.
        corruptionHandler = ReplaceFileCorruptionHandler { ByteArray(0) },
        produceFile = { context.dataStoreFile(FILE_NAME) },
    )

    override suspend fun read(): ByteArray? = dataStore.data.first().takeIf {
        it.isNotEmpty() }

    override suspend fun write(bytes: ByteArray) { dataStore.updateData { bytes } }

    override suspend fun clear() { dataStore.updateData { ByteArray(0) } }

    private companion object {
        const val KEY_ALIAS = "trailmark_entitlements"
        const val FILE_NAME = "entitlements.bin"
    }
}
