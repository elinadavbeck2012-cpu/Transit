package app.transitil.alerts

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.transitil.MainActivity
import app.transitil.R
import app.transitil.ui.clock
import app.transitil.ui.isolate
import java.time.Duration
import java.time.Instant

/** The words, sound and vibration of alerts. */
class AlertNotices(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    private fun channels() {
        val system = context.getSystemService(NotificationManager::class.java)
        system.createNotificationChannel(
            NotificationChannel(ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = VIBRATION
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        system.createNotificationChannel(NotificationChannel(ONGOING, context.getString(R.string.channel_ongoing), NotificationManager.IMPORTANCE_LOW))
    }

    fun allowed(): Boolean {
        channels()
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(ALERTS)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun open() = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun builder(channel: String, title: String, text: String): NotificationCompat.Builder {
        channels()
        return NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_bus).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open()).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    }

    /** Shown for as long as the alerts are on. */
    fun ongoing(progress: AlertProgress?, checkedAt: Instant?): Notification {
        val title: String
        val text: String
        if (progress == null) {
            title = context.getString(R.string.alerts_on)
            text = ""
        } else {
            val ride = progress.ride
            val stop = if (progress.riding) ride.alight ?: ride.board else ride.board
            title = context.getString(if (progress.riding) R.string.ongoing_ride else R.string.ongoing_wait, name(ride), progress.next.time.clock())
            text = listOfNotNull(
                stop.name, source(progress.next.source),
                checkedAt?.takeIf { progress.next.source == TimeSource.LIVE }?.let { context.getString(R.string.checked_at, it.clock()) },
            ).joinToString(" · ")
        }
        val stop = PendingIntent.getBroadcast(
            context, 1, Intent(context, AlertReceiver::class.java).setAction(AlertReceiver.STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return builder(ONGOING, title, text).setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, context.getString(R.string.alerts_stop), stop).build()
    }

    fun show(event: AlertEvent, now: Instant) {
        val ride = event.ride
        when (event) {
            is AlertEvent.Leave -> post(
                context.getString(R.string.alert_leave), context.getString(R.string.alert_leave_text, name(ride), ride.board.name, event.arrival.time.clock()), event.arrival,
            )
            is AlertEvent.Coming -> {
                val minutes = Duration.between(now, event.arrival.time).plusSeconds(30).toMinutes().toInt().coerceAtLeast(0)
                post(
                    if (minutes == 0) context.getString(R.string.alert_coming_now, name(ride)) else context.getString(R.string.alert_coming, name(ride), minutes),
                    ride.board.name, event.arrival,
                )
            }
            is AlertEvent.GetOff -> post(
                context.getString(R.string.alert_get_off), context.getString(R.string.get_off, ride.alight?.name.orEmpty()), event.arrival,
            )
            is AlertEvent.Missed -> post(
                context.getString(R.string.alert_missed, name(ride)), context.getString(R.string.alert_missed_text, ride.board.name, event.arrival.time.clock()), event.arrival,
            )
        }
    }

    fun tryOut() = post(context.getString(R.string.alert_try), context.getString(R.string.alert_try_text), null)

    @SuppressLint("MissingPermission")
    private fun post(title: String, text: String, from: Estimate?) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val all = listOfNotNull(text, from?.let { source(it.source) }).joinToString(" · ")
        // Each alert replaces the one before it, and sounds again.
        manager.cancel(ALERT_ID)
        manager.notify(
            ALERT_ID, builder(ALERTS, title, all).setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVibrate(VIBRATION).setDefaults(NotificationCompat.DEFAULT_SOUND).setAutoCancel(true).build(),
        )
    }

    private fun source(source: TimeSource) = context.getString(
        when (source) {
            TimeSource.LIVE -> R.string.live
            TimeSource.ESTIMATE -> R.string.by_timetable_and_delay
            TimeSource.TIMETABLE -> R.string.by_timetable
        },
    )

    private fun name(ride: AlertRide) =
        if (ride.line.number.isEmpty()) context.getString(R.string.alert_train) else context.getString(R.string.line_number, isolate(ride.line.number))

    companion object {
        const val ALERTS = "alerts"
        const val ONGOING = "ongoing"
        const val ALERT_ID = 2
        const val ONGOING_ID = 1
        private val VIBRATION = longArrayOf(0, 500, 250, 500, 250, 800)
    }
}
