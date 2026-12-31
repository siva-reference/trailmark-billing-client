package com.example.trailmark.billing.di

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.PurchasesUpdatedListener
import com.example.trailmark.billing.BillingGateway
import com.example.trailmark.billing.logging.BillingLogger
import com.example.trailmark.billing.logging.LogcatSink
import com.example.trailmark.billing.play.BillingConnection
import com.example.trailmark.billing.play.PlayBillingGateway
import com.example.trailmark.billing.play.PlayFlowStarter
import com.example.trailmark.billing.play.PlayProductDetailsSource
import com.example.trailmark.billing.play.PlayServiceClient
import com.example.trailmark.billing.play.ProductRepository
import com.example.trailmark.billing.play.PurchaseEventBus
import com.example.trailmark.billing.play.PurchaseLauncher
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The process-lifetime scope. Never cancelled: it lives as long as the BillingClient. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class BillingScope

/** The builder flag and the connection gate must agree on this. */
private const val AUTO_RECONNECT = true

@Module
@InstallIn(SingletonComponent::class)
object BillingModule {
    @Provides @Singleton
    fun billingLogger(): BillingLogger = BillingLogger(LogcatSink)

    @Provides @Singleton
    fun billingClient(
        @ApplicationContext context: Context,
        listener: PurchasesUpdatedListener,
    ): BillingClient = BillingClient.newBuilder(context)
        .setListener(listener)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts() // required; Map Credits can be paid for in cash
                .enablePrepaidPlans() // Trailmark sells a prepaid 1-month plan
                .build(),
        )
        .apply { if (AUTO_RECONNECT) enableAutoServiceReconnection() }
        .build()

    @Provides @Singleton @BillingScope
    fun billingScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @Singleton
    fun purchaseEventBus(
        @BillingScope scope: CoroutineScope,
        logger: BillingLogger,
    ): PurchaseEventBus = PurchaseEventBus(scope, logger)

    @Provides
    fun purchasesUpdatedListener(bus: PurchaseEventBus): PurchasesUpdatedListener = bus

    @Provides @Singleton
    fun billingConnection(
        client: BillingClient,
        logger: BillingLogger,
    ): BillingConnection =
        BillingConnection(
            PlayServiceClient(client), autoReconnect = AUTO_RECONNECT, logger = logger)

    @Provides @Singleton
    fun productRepository(client: BillingClient): ProductRepository =
        ProductRepository(PlayProductDetailsSource(client))

    @Provides @Singleton
    fun purchaseLauncher(
        client: BillingClient,
        connection: BillingConnection,
        products: ProductRepository,
        bus: PurchaseEventBus,
        logger: BillingLogger,
        @BillingScope scope: CoroutineScope,
    ): PurchaseLauncher<Activity> = PurchaseLauncher(
        connection, products, PlayFlowStarter(client), logger, bus.events, scope)

    @Provides @Singleton
    fun billingGateway(
        client: BillingClient,
        connection: BillingConnection,
        logger: BillingLogger,
        products: ProductRepository,
        launcher: @JvmSuppressWildcards PurchaseLauncher<Activity>,
        bus: PurchaseEventBus,
    ): BillingGateway =
        PlayBillingGateway(client, connection, logger, products, launcher, bus)
}
