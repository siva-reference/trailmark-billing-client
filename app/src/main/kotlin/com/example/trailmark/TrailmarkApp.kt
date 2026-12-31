package com.example.trailmark

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import com.example.trailmark.billing.pipeline.PurchaseSync
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class TrailmarkApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var purchaseSync: PurchaseSync

    /** Lets WorkManager build VerifyPurchaseWorker with its injected processor. */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate() // Hilt injects the fields here
        // Before any Activity exists: the listener collector, then the foreground
        // observer.
        purchaseSync.start(ProcessLifecycleOwner.get().lifecycle)
    }
}
