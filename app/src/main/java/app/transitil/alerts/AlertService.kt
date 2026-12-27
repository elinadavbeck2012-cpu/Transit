package app.transitil.alerts

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import app.transitil.TransitApp
import app.transitil.data.GeoPoint
import app.transitil.data.LiveSnapshot
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Follows the vehicle while the screen is off. Runs only while alerts are on. */
class AlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val services by lazy { (application as TransitApp).services }
    private val alerts by lazy { services.alerts as PhoneAlerts }
    private val notices by lazy { AlertNotices(this) }
    private val awake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "transit:alerts") }
    private var following: Job? = null
    /** Closing with the last number keeps the service open if new alerts were turned on meanwhile. */
    @Volatile private var lastStart = 0
    @Volatile private var here: Pair<Instant, GeoPoint>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Called again when the app opens, and then Android allows the location that it refused after an alarm.
        lastStart = startId
        goForeground()
        if (following == null) following = scope.launch {
            alerts.active.collectLatest { plan ->
                if (plan == null) stopSelf(lastStart) else follow(plan)
            }
        }
        return START_STICKY
    }

    private fun goForeground() {
        val notification = notices.ongoing(alerts.active.value?.let { AlertTracker(it, alerts.progress).progress() }, null)
        val plain = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val withLocation = if (Build.VERSION.SDK_INT >= 29) plain or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, AlertNotices.ONGOING_ID, notification, if (services.location.hasPermission()) withLocation else plain)
        } catch (e: SecurityException) {
            ServiceCompat.startForeground(this, AlertNotices.ONGOING_ID, notification, plain)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun follow(plan: AlertPlan) {
        val tracker = AlertTracker(plan, alerts.progress)
        var answer: Pair<AlertStop, LiveSnapshot>? = null
        var asked: AlertStop? = null
        var nextCheck = Instant.MIN
        var locating: Job? = null
        try {
            while (!tracker.finished) {
                awake.acquire(Duration.ofMinutes(2).toMillis())
                val stop = tracker.watchedStop!!
                val code = stop.code
                var now = Instant.now()
                if (code != null && (now >= nextCheck || asked != stop)) {
                    asked = stop
                    try {
                        answer = stop to services.realtime.arrivals(code)
                    } catch (e: IOException) {
                        // The last answer grows old by itself, and then the timetable takes over.
                    }
                    now = Instant.now()
                    val wait = Duration.between(now, tracker.progress()!!.next.time)
                    nextCheck = now.plusSeconds(if (wait > Duration.ofMinutes(15)) 60 else 30)
                }
                if (tracker.wantsLocation(now)) {
                    if (locating == null) locating = scope.launch { services.location.updates().collect { here = Instant.now() to it } }
                } else {
                    locating?.cancel()
                    locating = null
                }
                val snapshot = answer?.takeIf { it.first == stop }?.second
                val point = here?.takeIf { it.first > now.minusSeconds(60) }?.second
                val events = tracker.update(now, snapshot, point)
                alerts.progress = tracker.save()
                events.forEach { notices.show(it, now) }
                tracker.progress()?.let {
                    NotificationManagerCompat.from(this).run {
                        if (areNotificationsEnabled()) notify(AlertNotices.ONGOING_ID, notices.ongoing(it, snapshot?.checkedAt))
                    }
                    // Moves ahead as long as this runs. If the phone closes the app, it brings the alerts back.
                    alerts.wakeAt(now.plus(Duration.ofMinutes(3)))
                    delay(10_000)
                }
            }
        } finally {
            locating?.cancel()
        }
        if (alerts.active.value === plan) alerts.stop()
    }

    override fun onDestroy() {
        scope.cancel()
        if (awake.isHeld) awake.release()
        super.onDestroy()
    }
}
