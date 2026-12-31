package com.example.trailmark.billing.di

import android.content.Context
import androidx.work.WorkManager
import com.example.trailmark.billing.BillingGateway
import com.example.trailmark.billing.logging.BillingLogger
import com.example.trailmark.billing.pipeline.PurchaseBackend
import com.example.trailmark.billing.pipeline.PurchaseCatalog
import com.example.trailmark.billing.pipeline.PurchaseProcessor
import com.example.trailmark.billing.pipeline.PurchaseSync
import com.example.trailmark.billing.pipeline.SuspendedSubscriptionHandler
import com.example.trailmark.billing.pipeline.VerificationScheduler
import com.example.trailmark.billing.pipeline.WorkManagerVerificationScheduler
import com.example.trailmark.entitlements.cache.EntitlementCache
import com.example.trailmark.entitlements.cache.SnapshotStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/** The app's version name, sent with every verify call. Bound in :app. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AppVersion

/**
 * The pipeline's graph. :app binds the three things :billing can't know:
 * [PurchaseBackend], [SnapshotStore] and the [AppVersion] string (AppBillingModule).
 */
@Module
@InstallIn(SingletonComponent::class)
object PipelineModule {

    @Provides @Singleton
    fun purchaseCatalog(): PurchaseCatalog = PurchaseCatalog.Trailmark

    @Provides @Singleton
    fun entitlementCache(store: SnapshotStore): EntitlementCache = EntitlementCache(store)

    @Provides @Singleton
    fun verificationScheduler(
        @ApplicationContext context: Context,
    ): VerificationScheduler =
        WorkManagerVerificationScheduler(WorkManager.getInstance(context))

    @Provides @Singleton
    fun purchaseProcessor(
        backend: PurchaseBackend,
        gateway: BillingGateway,
        cache: EntitlementCache,
        scheduler: VerificationScheduler,
        catalog: PurchaseCatalog,
        logger: BillingLogger,
        @AppVersion appVersion: String,
    ): PurchaseProcessor = PurchaseProcessor(backend, gateway, cache, scheduler, catalog,
        logger, appVersion)

    @Provides @Singleton
    fun purchaseSync(
        gateway: BillingGateway,
        processor: PurchaseProcessor,
        backend: PurchaseBackend,
        cache: EntitlementCache,
        @BillingScope scope: CoroutineScope,
    ): PurchaseSync = PurchaseSync(gateway, processor, backend, cache, scope)

    @Provides @Singleton
    fun suspendedSubscriptionHandler(
        @ApplicationContext context: Context,
    ): SuspendedSubscriptionHandler =
        SuspendedSubscriptionHandler(context.packageName)
}
