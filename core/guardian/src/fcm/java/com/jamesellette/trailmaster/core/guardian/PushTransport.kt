package com.jamesellette.trailmaster.core.guardian

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

internal object PushTransport {
    val available = BuildConfig.FCM_APP.isNotEmpty()

    @Synchronized
    fun reconcile(context: Context, zones: Set<String>) {
        val prefs = context.getSharedPreferences("guardian", Context.MODE_PRIVATE)
        val old = prefs.getStringSet("pilot_topics", emptySet()).orEmpty().toSet()
        if (!available || (old.isEmpty() && zones.isEmpty())) return
        if (FirebaseApp.getApps(context).none { it.name == FirebaseApp.DEFAULT_APP_NAME }) {
            FirebaseApp.initializeApp(context, FirebaseOptions.Builder()
                .setApplicationId(BuildConfig.FCM_APP).setProjectId(BuildConfig.FCM_PROJECT)
                .setGcmSenderId(BuildConfig.FCM_SENDER).setApiKey(BuildConfig.FCM_KEY).build())
        }
        val client = FirebaseMessaging.getInstance()
        // Keep failed removals in the list so the next check retries them.
        val desired = if (prefs.getBoolean("pilot_enabled",false)) zones else emptySet()
        prefs.edit().putStringSet("pilot_topics",old + desired).apply()
        client.isAutoInitEnabled = desired.isNotEmpty()
        for (zone in old - desired) {
            client.unsubscribeFromTopic("guardian_nws_$zone").addOnSuccessListener {
                synchronized(this) {
                    val known = prefs.getStringSet("pilot_topics",emptySet()).orEmpty()
                    // A new check may have subscribed again while removal was pending.
                    if (zone !in prefs.getStringSet("pilot_zones", emptySet()).orEmpty()) {
                        prefs.edit().putStringSet("pilot_topics", known - zone).apply()
                    }
                }
            }
        }
        for (zone in desired) client.subscribeToTopic("guardian_nws_$zone")
    }
}

class GuardianMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val prefs = getSharedPreferences("guardian", MODE_PRIVATE)
        val zone = message.from?.takeIf { it.startsWith("/topics/guardian_nws_") }
            ?.removePrefix("/topics/guardian_nws_") ?: return
        val now = System.currentTimeMillis()
        if (!prefs.getBoolean("pilot_enabled",false) || prefs.getLong("pilot_until",0) <= now ||
            zone !in prefs.getStringSet("pilot_zones",emptySet()).orEmpty()) return
        val data = message.data
        val id = data["id"]?.takeIf { it.isNotBlank() && it.length <= 512 } ?: return
        val deadline = data["deadline"]?.toLongOrNull() ?: return
        if (data["type"] != "guardian_nws_refresh" || deadline <= now || deadline > now + 900000) return
        val work = OneTimeWorkRequestBuilder<GuardianRefreshWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("id" to id,"deadline" to deadline.toString(),"zone" to zone))
            .addTag("guardian-pilot").build()
        WorkManager.getInstance(this).enqueueUniqueWork("guardian-pilot:$id", ExistingWorkPolicy.KEEP,work)
    }
}
