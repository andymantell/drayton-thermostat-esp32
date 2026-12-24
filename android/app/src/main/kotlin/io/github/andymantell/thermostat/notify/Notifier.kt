package io.github.andymantell.thermostat.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.andymantell.thermostat.MainActivity
import io.github.andymantell.thermostat.R
import io.github.andymantell.thermostat.ThermostatApp
import io.github.andymantell.thermostat.data.HeatingRepository
import io.github.andymantell.thermostat.data.Outcome
import io.github.andymantell.thermostat.data.Push
import io.github.andymantell.thermostat.model.Floor
import io.github.andymantell.thermostat.ui.clockTime
import io.github.andymantell.thermostat.ui.degrees
import io.github.andymantell.thermostat.ui.exactDegrees
import io.github.andymantell.thermostat.ui.whenText
import kotlinx.coroutines.launch

/** Turns push messages into notifications, one of each kind for each floor. */
class Notifier(private val context: Context, private val repository: HeatingRepository) {
    private val manager = NotificationManagerCompat.from(context)
    private val shown = mutableMapOf<Floor, Push.OverrideSet>()
    private val newest = mutableMapOf<Floor, Long>()

    init {
        val system = context.getSystemService(NotificationManager::class.java)
        system.createNotificationChannels(
            listOf(
                NotificationChannel(CHANGES, "Temporary changes", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "When a floor's temperature is changed from its schedule" },
                NotificationChannel(COLD, "Cold warnings", NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = "When the heating is off and a floor drops below 10°" },
                NotificationChannel(FAULTS, "Faults", NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = "When a sensor fails or a thermostat is offline for 6 hours" },
            ),
        )
    }

    val allowed: Boolean
        get() = manager.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /** For the demo, whose clock can go backwards. */
    fun forget() {
        shown.clear()
        newest.clear()
        manager.cancelAll()
    }

    fun receive(push: Push) {
        val name = push.floor.label
        when (push) {
            is Push.OverrideSet -> {
                // Messages can arrive late or twice.
                if (push.setAt < newest.getOrDefault(push.floor, 0) || push.until <= repository.backend.now()) return
                newest[push.floor] = push.setAt
                shown[push.floor] = push
                showOverride(push, goingBack = false)
            }
            is Push.OverrideCleared -> {
                if (push.setAt < newest.getOrDefault(push.floor, 0)) return
                newest[push.floor] = push.setAt
                shown.remove(push.floor)
                cancel(CHANGES, push.floor)
            }
            is Push.Cold -> show(
                COLD, push.floor, "$name is ${exactDegrees(push.temp)} and the heating is off",
                "It won't warm up until the heating is switched on.",
            )
            is Push.ColdCleared -> cancel(COLD, push.floor)
            is Push.SensorFailed -> show(
                SENSOR, push.floor, "$name can't read the temperature",
                if (push.heatingOn) "It has stopped heating." else "It can't warn you if it gets cold.",
            )
            is Push.SensorRecovered -> cancel(SENSOR, push.floor)
            is Push.Offline -> show(
                OFFLINE, push.floor, "$name has been offline since ${clockTime(push.since)}",
                when {
                    push.heatingOn -> "It may still be heating to its saved schedule, but changes won't reach it."
                    push.offUnconfirmed -> "It never confirmed that the heating is off, so it may still be heating."
                    else -> "It can't warn you if it gets cold."
                },
            )
            is Push.Online -> cancel(OFFLINE, push.floor)
        }
    }

    private fun showOverride(push: Push.OverrideSet, goingBack: Boolean) {
        val now = repository.backend.now()
        val away = repository.state.value.floor(push.floor).settings?.activeAway(now) != null
        val where = if (push.onThermostat) "Set on the thermostat." else "Set in the app."
        show(
            CHANGES,
            push.floor,
            "${push.floor.label}: ${degrees(push.target)} until ${whenText(push.until, now)}",
            if (!goingBack) where else if (away) "Going back to Away" else "Going back to schedule",
        ) {
            setTimeoutAfter((push.until - now) * 1000)
            if (!goingBack) {
                val intent = Intent(context, BackToSchedule::class.java)
                    .putExtra(EXTRA_FLOOR, push.floor.name)
                    .putExtra(EXTRA_SET_AT, push.setAt)
                addAction(
                    0, if (away) "Back to Away" else "Back to schedule",
                    PendingIntent.getBroadcast(
                        context, push.floor.ordinal, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
        }
    }

    suspend fun goBack(floor: Floor, setAt: Long) {
        val push = shown[floor]?.takeIf { it.setAt == setAt }
        push?.let { showOverride(it, goingBack = true) }
        val outcome = repository.cancelOverride(floor, setAt)
        repository.refresh(withHistory = false)
        // The thermostat's own confirmation clears it. If the change wasn't sent, offer the button again.
        if (outcome != Outcome.Sent && push != null && shown[floor] === push) showOverride(push, goingBack = false)
    }

    private fun show(
        kind: String,
        floor: Floor,
        title: String,
        text: String,
        more: NotificationCompat.Builder.() -> Unit = {},
    ) {
        if (!allowed) return
        val open = PendingIntent.getActivity(
            context, 10 + floor.ordinal,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_FLOOR, floor.name)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(context, if (kind == SENSOR || kind == OFFLINE) FAULTS else kind)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            // A new cold warning should make a sound again. A further change to a temperature shouldn't.
            .setOnlyAlertOnce(kind == CHANGES)
            .apply(more)
            .build()
        try {
            manager.notify(kind, floor.ordinal, notification)
        } catch (_: SecurityException) {
            // Permission was taken away just now.
        }
    }

    private fun cancel(kind: String, floor: Floor) = manager.cancel(kind, floor.ordinal)

    companion object {
        const val EXTRA_FLOOR = "floor"
        const val EXTRA_SET_AT = "setAt"

        // Channels. The first two are also kinds of notification, and faults come in two kinds.
        private const val CHANGES = "changes"
        private const val COLD = "cold"
        private const val FAULTS = "faults"
        private const val SENSOR = "sensor"
        private const val OFFLINE = "offline"
    }
}

/** The button on a temporary change. It works without opening the app. */
class BackToSchedule : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as ThermostatApp
        val floor = intent.getStringExtra(Notifier.EXTRA_FLOOR)?.let(Floor::valueOf) ?: return
        val result = goAsync()
        app.scope.launch {
            try {
                app.notifier.goBack(floor, intent.getLongExtra(Notifier.EXTRA_SET_AT, 0))
            } finally {
                result.finish()
            }
        }
    }
}
