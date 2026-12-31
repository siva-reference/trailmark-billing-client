package com.example.trailmark.billing.pipeline

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.logging.hashToken
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Queues a durable retry of one verification. */
interface VerificationScheduler {
    fun schedule(request: VerificationRequest)
    fun cancel(purchaseToken: String)
}

class WorkManagerVerificationScheduler(
        private val workManager: WorkManager) : VerificationScheduler {
    override fun schedule(request: VerificationRequest) {
        val work = OneTimeWorkRequestBuilder<VerifyPurchaseWorker>()
            .setInputData(VerificationInput.toData(request))
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(FIRST_RUN_DELAY_MINUTES, TimeUnit.MINUTES)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        workManager.enqueueUniqueWork(
            uniqueName(request.purchaseToken), ExistingWorkPolicy.KEEP, work)
    }

    override fun cancel(purchaseToken: String) {
        workManager.cancelUniqueWork(uniqueName(purchaseToken))
    }

    internal companion object {
        /** Lets the inline call finish first, and cancel this job. */
        const val FIRST_RUN_DELAY_MINUTES = 2L
        const val BACKOFF_SECONDS = 30L
        const val TAG = "verify-purchase"

        /** The token's hash, not the token: work names show up in diagnostics. */
        fun uniqueName(purchaseToken: String) = "$TAG-${hashToken(purchaseToken)}"
    }
}

/**
 * Retries one verification until the server answers. Runs without the app on screen,
 * so a purchase made just before the user lost signal is still verified, and
 * acknowledged by the server, inside Play's three-day window.
 */
@HiltWorker
class VerifyPurchaseWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val processor: PurchaseProcessor,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val request = VerificationInput.fromData(inputData) ?: return Result.failure()
        val outcome = processor.retry(request)
        return when (WorkDecision.after(outcome, request.purchasedAt, Instant.now())) {
            WorkDecision.DONE -> Result.success()
            WorkDecision.RETRY -> Result.retry()
            WorkDecision.GIVE_UP -> Result.failure()
        }
    }
}

enum class WorkDecision {
    DONE, RETRY, GIVE_UP;

    companion object {
        /** Play refunds an unacknowledged purchase after this. */
        private val WINDOW: Duration = Duration.ofDays(3)

        /** Any answer ends the job. Only "no answer" is worth another try. */
        fun after(
            outcome: ProcessingOutcome, purchasedAt: Instant, now: Instant): WorkDecision =
            when {
                outcome !is ProcessingOutcome.Deferred -> DONE
                now.isBefore(purchasedAt.plus(WINDOW)) -> RETRY
                else -> GIVE_UP
            }
    }
}

/**
 * The request, flattened into WorkManager's Data (which is stored in the app's
 * private database).
 */
internal object VerificationInput {
    private const val TOKEN = "token"
    private const val PRODUCTS = "products"
    private const val KIND = "kind"
    private const val ACCOUNT = "account"
    private const val PROFILE = "profile"
    private const val PURCHASED_AT = "purchasedAt"
    private const val APP_VERSION = "appVersion"

    fun toData(request: VerificationRequest): Data = Data.Builder()
        .putString(TOKEN, request.purchaseToken)
        .putStringArray(PRODUCTS, request.productIds.toTypedArray())
        .putString(KIND, request.kind.name)
        .putString(ACCOUNT, request.obfuscatedAccountId)
        .putString(PROFILE, request.obfuscatedProfileId)
        .putLong(PURCHASED_AT, request.purchasedAt.toEpochMilli())
        .putString(APP_VERSION, request.appVersion)
        .build()

    /** Null when the input can't be read, which no retry will fix. */
    fun fromData(data: Data): VerificationRequest? {
        val purchasedAt = data.getLong(PURCHASED_AT, -1L).takeIf { it >= 0 } ?: return null
        return VerificationRequest(
            purchaseToken = data.getString(TOKEN) ?: return null,
            productIds = data.getNullableStringArray(PRODUCTS)?.filterNotNull()
                ?: return null,
            kind = ProductKind.entries.firstOrNull { it.name == data.getString(KIND) }
                ?: return null,
            obfuscatedAccountId = data.getString(ACCOUNT),
            obfuscatedProfileId = data.getString(PROFILE),
            purchasedAt = Instant.ofEpochMilli(purchasedAt),
            appVersion = data.getString(APP_VERSION) ?: return null,
        )
    }
}
