package com.example.trailmark.push

import com.example.trailmark.billing.pipeline.PurchaseSync
import com.example.trailmark.billing.pipeline.SyncReason
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * The backend's nudge after an RTDN changed something (Chapter 12). The message says
 * only that something changed. Access always comes from our own API: a push can
 * arrive late, twice or out of order, and its payload isn't covered by the API's auth.
 */
@AndroidEntryPoint
class TrailmarkMessagingService : FirebaseMessagingService() {

    @Inject lateinit var purchaseSync: PurchaseSync

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data[TYPE] == ENTITLEMENTS_CHANGED) {
            // runs on the app-scoped @BillingScope
            purchaseSync.requestSync(SyncReason.SERVER_PUSH)
        }
    }

    @Suppress("OVERRIDE_DEPRECATION") // deprecated in this Firebase release, still called
    override fun onNewToken(token: String) {
        // Registering the FCM token with the backend belongs to the session: Chapter 13
        // replaces this body with AccountCoordinator's registration.
    }

    private companion object {
        const val TYPE = "type"
        const val ENTITLEMENTS_CHANGED = "entitlements_changed"
    }
}
