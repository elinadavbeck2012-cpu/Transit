package app.transitil

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import app.transitil.alerts.AlertNotices
import app.transitil.alerts.AlertPlan
import app.transitil.alerts.AlertReceiver
import app.transitil.alerts.AlertRide
import app.transitil.alerts.AlertService
import app.transitil.alerts.AlertStop
import app.transitil.alerts.Alerts
import app.transitil.alerts.PhoneAlerts
import app.transitil.data.GeoPoint
import app.transitil.data.LineRef
import app.transitil.data.LiveSnapshot
import app.transitil.data.LiveVehicle
import app.transitil.data.Mode
import app.transitil.data.RealtimeSource
import app.transitil.location.LocationSource
import app.transitil.location.Position
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.temporal.ChronoUnit

class AlertTestApp : TransitApp() {
    var answer: () -> LiveSnapshot = { throw IOException("down") }
    lateinit var phone: PhoneAlerts
    override fun onCreate() {
        phone = PhoneAlerts(this)
        services = object : Services by (Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Services::class.java)) { _, m, _ -> error(m.name) } as Services) {
            override val alerts: Alerts = phone
            override val realtime = object : RealtimeSource {
                override suspend fun arrivals(stopCode: Int) = answer()
                override suspend fun position(vehicle: LiveVehicle, stopCode: Int): GeoPoint? = null
            }
            override val location = object : LocationSource {
                override fun hasPermission() = false
                override fun isEnabled() = false
                override fun updates() = flowOf<Position>()
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = AlertTestApp::class)
class AlertServiceTest {
    private val app = context as AlertTestApp
    private val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val line = LineRef(1, "5", Mode.BUS, "בדיקה", "בית")
    private val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
    private fun plan(minutes: Long) = AlertPlan(listOf(AlertRide(line, now.minusSeconds(60), AlertStop(1, "אלף", 5001, now.plusSeconds(minutes * 60), GeoPoint(32.0, 34.8)))))

    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!check() && System.currentTimeMillis() < end) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue(what, check())
    }
    private fun alert() = shadowOf(manager).getNotification(AlertNotices.ALERT_ID)
    private fun title(n: android.app.Notification) = n.extras.getCharSequence("android.title").toString().filter { it !in "\u2066\u2067\u2068\u2069" }

    @Test fun `it alerts from the live source and closes when turned off from the notification`() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        // Planned in 20 minutes, but really two minutes away.
        app.answer = { LiveSnapshot(Instant.now(), listOf(LiveVehicle("j", "1", line, now.minusSeconds(60), Instant.now().plusSeconds(120)))) }
        app.phone.start(plan(20))
        val service = Robolectric.buildService(AlertService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
        assertNotNull("shown at once", shadowOf(service.get()).lastForegroundNotification)
        until("no alert") { alert() != null }
        assertEquals("קו 5 מגיע בעוד 2 דק׳", title(alert()))
        assertTrue(app.phone.progress!!.contains("\"announced\":true"))
        AlertReceiver().onReceive(app, Intent(AlertReceiver.STOP))
        until("still running") { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
    }

    @Test fun `without internet it alerts by the timetable`() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        app.phone.start(plan(4))
        val service = Robolectric.buildService(AlertService::class.java, shadowOf(app).nextStartedService).create().startCommand(0, 1)
        until("no alert") { alert() != null }
        assertTrue(alert().extras.getCharSequence("android.text").toString().endsWith("לפי לוח זמנים"))
        service.destroy()
    }

    @Test fun `started again by Android with nothing to do, it closes`() {
        val service = Robolectric.buildService(AlertService::class.java, null).create().startCommand(0, 1)
        until("still running") { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
    }
}
