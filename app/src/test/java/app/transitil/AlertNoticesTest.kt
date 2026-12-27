package app.transitil

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import app.transitil.alerts.AlertEvent
import app.transitil.alerts.AlertNotices
import app.transitil.alerts.AlertPlan
import app.transitil.alerts.AlertProgress
import app.transitil.alerts.AlertRide
import app.transitil.alerts.AlertService
import app.transitil.alerts.AlertSettings
import app.transitil.alerts.AlertStop
import app.transitil.alerts.Estimate
import app.transitil.alerts.PhoneAlerts
import app.transitil.alerts.TimeSource
import app.transitil.data.GeoPoint
import app.transitil.data.LineRef
import app.transitil.data.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.time.temporal.ChronoUnit

@RunWith(RobolectricTestRunner::class)
class AlertNoticesTest {
    private val now = Instant.parse("2027-01-05T08:00:00Z")
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val notices = AlertNotices(context)
    private fun ride(at: Instant) =
        AlertRide(LineRef(1, "5", Mode.BUS, "בדיקה", "בית"), at, AlertStop(1, "אלף", 5001, at, GeoPoint(32.0, 34.8)), AlertStop(2, "בית", 5002, at.plusSeconds(600), GeoPoint(32.1, 34.8)))

    private fun shown(event: AlertEvent): Pair<String, String> {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notices.show(event, now)
        val n = shadowOf(manager).getNotification(AlertNotices.ALERT_ID)
        assertEquals(AlertNotices.ALERTS, n.channelId)
        fun text(key: String) = n.extras.getCharSequence(key).toString().filter { it !in "\u2066\u2067\u2068\u2069" }
        return text(Notification.EXTRA_TITLE) to text(Notification.EXTRA_TEXT)
    }

    @Test fun `every alert says where its time comes from`() {
        val r = ride(now)
        assertEquals("קו 5 מגיע בעוד 5 דק׳" to "אלף · זמן אמת", shown(AlertEvent.Coming(r, Estimate(now.plusSeconds(290), TimeSource.LIVE))))
        assertEquals("זמן לצאת עכשיו" to "קו 5, אלף, ב-10:08 · לפי לוח זמנים", shown(AlertEvent.Leave(r, Estimate(now.plusSeconds(480), TimeSource.TIMETABLE))))
        assertEquals("מתקרבים לירידה" to "ירידה: בית · לפי לוח זמנים ולפי האיחור האחרון שנמדד", shown(AlertEvent.GetOff(r, Estimate(now, TimeSource.ESTIMATE))))
        assertEquals("ייתכן שקו 5 כבר עבר", shown(AlertEvent.Missed(r, Estimate(now, TimeSource.TIMETABLE))).first)
        val ongoing = notices.ongoing(AlertProgress(r, false, Estimate(now, TimeSource.LIVE)), now)
        assertTrue(ongoing.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("נבדק ב-"))
    }

    @Test fun `without permission nothing is shown and nothing crashes`() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notices.tryOut()
        assertNull(shadowOf(manager).getNotification(AlertNotices.ALERT_ID))
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(notices.allowed())
    }

    @Test fun `a near alert starts the service, a far one waits for an alarm, an old one is dropped`() {
        val alerts = PhoneAlerts(context)
        val app = shadowOf(context as Application)
        fun started(): Intent? = app.nextStartedService
        val t = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        alerts.start(AlertPlan(listOf(ride(t.plusSeconds(600)))))
        assertEquals(AlertService::class.java.name, started()!!.component!!.className)
        val alarms = shadowOf(context.getSystemService(android.app.AlarmManager::class.java))
        assertNull(alarms.peekNextScheduledAlarm())
        val far = AlertPlan(listOf(ride(t.plusSeconds(10 * 3600))))
        alerts.start(far)
        assertNull(started())
        assertNotNull(alarms.peekNextScheduledAlarm())
        // What was turned on is still on after the app was closed.
        assertEquals(far, PhoneAlerts(context).active.value)
        alerts.stop()
        assertNull(alarms.peekNextScheduledAlarm())
        assertNull(PhoneAlerts(context).active.value)
        alerts.start(AlertPlan(listOf(ride(t.minusSeconds(10 * 3600)))))
        assertNull(alerts.active.value)
    }

    @Test fun `settings are kept`() {
        PhoneAlerts(context).change(AlertSettings(10, 2))
        assertEquals(AlertSettings(10, 2), PhoneAlerts(context).settings.value)
    }
}
