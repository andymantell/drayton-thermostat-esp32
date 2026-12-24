package io.github.andymantell.thermostat.pushtest

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.PowerManager
import org.json.JSONException
import org.json.JSONObject
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import java.util.Locale

/** Woken by Google Play services when a message arrives, even if the app is closed. */
class PushTestService : PushService() {
    private val results by lazy { Results(this) }

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        val keys = endpoint.pubKeySet ?: return onRegistrationFailed(FailedReason.INTERNAL_ERROR, instance)
        results.problem = null
        results.address = JSONObject()
            .put("endpoint", endpoint.url)
            .put("keys", JSONObject().put("p256dh", keys.pubKey).put("auth", keys.auth))
            .toString()
    }

    override fun onMessage(message: PushMessage, instance: String) {
        val received = System.currentTimeMillis()
        if (!message.decrypted) return results.add("Arrived but could not be decrypted")
        val json = try {
            JSONObject(message.content.decodeToString())
        } catch (_: JSONException) {
            return results.add("Arrived but could not be read")
        }
        val name = json.optString("name")
        val seconds = (received - json.optLong("sentAt", received)) / 1000.0
        val delay = String.format(Locale.UK, "%.1f s", seconds)
        results.add("$name: took $delay, ${phoneState()}")
        notify(name, "Took $delay to arrive")
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        results.address = null
        results.problem = reason.name
    }

    override fun onUnregistered(instance: String) {
        results.address = null
        results.problem = "UNREGISTERED"
    }

    private fun phoneState(): String {
        val power = getSystemService(PowerManager::class.java)
        return when {
            power.isDeviceIdleMode -> "phone in deep sleep"
            power.isInteractive -> "screen on"
            else -> "screen off"
        }
    }

    private fun notify(title: String, text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Test messages", NotificationManager.IMPORTANCE_HIGH),
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            System.currentTimeMillis().toInt(),
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private companion object {
        const val CHANNEL = "test"
    }
}
