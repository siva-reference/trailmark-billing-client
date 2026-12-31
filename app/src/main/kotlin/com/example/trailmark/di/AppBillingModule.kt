package com.example.trailmark.di

import android.content.Context
import com.example.trailmark.backend.HttpPurchaseBackend
import com.example.trailmark.backend.SessionTokenProvider
import com.example.trailmark.billing.di.AppVersion
import com.example.trailmark.billing.pipeline.PurchaseBackend
import com.example.trailmark.entitlements.KeystoreSnapshotStore
import com.example.trailmark.entitlements.cache.SnapshotStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * What :billing's PipelineModule needs from the app. [SessionTokenProvider] is
 * bound in Chapter 13.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppBillingModule {

    @Provides @Singleton
    fun snapshotStore(@ApplicationContext context: Context): SnapshotStore =
        KeystoreSnapshotStore(context)

    @Provides @Singleton
    fun purchaseBackend(session: SessionTokenProvider): PurchaseBackend =
        HttpPurchaseBackend(baseUrl = "https://api.example.com", session = session)

    @Provides @AppVersion
    fun appVersion(@ApplicationContext context: Context): String =
        // the Int overload is deprecated on API 33+, and still works
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
            ?: "unknown"

    /**
     * No session yet: every backend call answers 401 and is treated as "no answer". Bind
     * your own sign-in here (Chapter 13).
     */
    @Provides @Singleton
    fun sessionTokenProvider(): SessionTokenProvider = SessionTokenProvider { null }
}
