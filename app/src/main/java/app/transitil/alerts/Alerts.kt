package app.transitil.alerts

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.AlarmManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import app.transitil.TransitApp
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONException

data class AlertSettings(val leadMinutes: Int = 5, val stopsBefore: Int = 1)

/** One set of alerts at a time: for a line at a stop, or for a whole trip. */
interface Alerts {
    val active: StateFlow<AlertPlan?>
    val settings: StateFlow<AlertSettings>
    fun change(settings: AlertSettings)
    /** Replaces any earlier alerts. */
    fun start(plan: AlertPlan)
    fun stop()
    /** Continues alerts that Android interrupted. */
    fun resume()
    /** False when Android would not show them. */
    fun allowed(): Boolean
    fun tryOut()
}

/** Keeps the alerts on the phone, and wakes [AlertService] in time. */
class PhoneAlerts(private val context: Context) : Alerts {
    private val store = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)
    private val notices = AlertNotices(context)
    override val active = MutableStateFlow(read())
    override val settings = MutableStateFlow(AlertSettings(store.getInt("lead", 5), store.getInt("stops", 1)))

    private fun read(): AlertPlan? = try {
        store.getString("plan", null)?.let(AlertPlan::parse)
    } catch (e: JSONException) {
        null
    }

    override fun change(settings: AlertSettings) {
        store.edit { putInt("lead", settings.leadMinutes).putInt("stops", settings.stopsBefore) }
        this.settings.value = settings
    }

    override fun start(plan: AlertPlan) {
        store.edit { putString("plan", plan.toJson()).remove("progress") }
        active.value = plan
        resume()
    }

    override fun stop() {
        store.edit { remove("plan").remove("progress") }
        // The service sees this and closes. Stopping it from here could hit it before it has shown itself, and Android crashes the app for that.
        active.value = null
        context.getSystemService(AlarmManager::class.java).cancel(wakeUp())
    }

    var progress: String?
        get() = store.getString("progress", null)
        set(value) = store.edit { putString("progress", value) }

    override fun resume() {
        val plan = active.value ?: return
        val now = Instant.now()
        val end = plan.rides.last().let { it.alight ?: it.board }.time
        // The phone may have been off for the whole trip.
        if (now > end.plus(Duration.ofHours(2))) return stop()
        val first = plan.rides.first().board.time.minus(maxOf(plan.walk ?: Duration.ZERO, plan.lead)).minus(WATCH_BEFORE)
        if (now < first) return wakeAt(first)
        try {
            ContextCompat.startForegroundService(context, Intent(context, AlertService::class.java))
        } catch (e: IllegalStateException) {
            // Android allows this only from an open app or an exact alarm. The next alarm tries again.
            wakeAt(now.plusSeconds(60))
        }
    }

    /** Also set again and again while the service runs, so that it returns if the phone closes it. */
    @SuppressLint("MissingPermission")
    fun wakeAt(time: Instant) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (AlarmManagerCompat.canScheduleExactAlarms(alarms)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time.toEpochMilli(), wakeUp())
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time.toEpochMilli(), wakeUp())
    }

    private fun wakeUp() = PendingIntent.getBroadcast(
        context, 0, Intent(context, AlertReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    override fun allowed() = notices.allowed()
    override fun tryOut() = notices.tryOut()

    private companion object {
        val WATCH_BEFORE: Duration = Duration.ofMinutes(30)
    }
}

/** Runs at the time that was set, after the phone restarts, and after the app is updated. */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alerts = (context.applicationContext as TransitApp).services.alerts
        if (intent.action == STOP) alerts.stop() else alerts.resume()
    }

    companion object {
        const val STOP = "app.transitil.STOP_ALERTS"
    }
}
