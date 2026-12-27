package app.transitil

import app.transitil.alerts.AlertEvent
import app.transitil.alerts.AlertPlan
import app.transitil.alerts.AlertRide
import app.transitil.alerts.AlertStop
import app.transitil.alerts.AlertTracker
import app.transitil.alerts.TimeSource
import app.transitil.data.GeoPoint
import app.transitil.data.LineRef
import app.transitil.data.LiveSnapshot
import app.transitil.data.LiveVehicle
import app.transitil.data.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Duration
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class AlertTrackerTest {
    private val t0 = Instant.parse("2027-01-05T08:00:00Z")
    private fun at(minutes: Double) = t0.plusSeconds((minutes * 60).toLong())
    private val line = LineRef(1, "5", Mode.BUS, "בדיקה", "בית")
    private fun stop(name: String, minutes: Int, code: Int) = AlertStop(code, name, code, at(minutes.toDouble()), GeoPoint(32.0 + code / 100.0, 34.8))
    private val first = AlertRide(line, at(0.0), stop("א", 20, 1), stop("ד", 40, 4), stop("ג", 36, 3))
    private val second = AlertRide(line.copy(routeId = 2, number = "7"), at(30.0), stop("ה", 50, 5), stop("ז", 60, 7), stop("ו", 57, 6))

    private fun live(now: Instant, expected: Instant, ride: AlertRide = first) =
        LiveSnapshot(now, listOf(LiveVehicle("j", "1", ride.line, ride.tripStart, expected)))

    /** Runs every ten seconds, as the service does, and tells at which minute each alert came. */
    private fun run(tracker: AlertTracker, from: Int, to: Int, me: (Double) -> GeoPoint? = { null }, live: (AlertTracker, Instant) -> LiveSnapshot? = { _, _ -> null }) = buildList {
        for (s in from * 60..to * 60 step 10) {
            val now = t0.plusSeconds(s.toLong())
            tracker.update(now, live(tracker, now), me(s / 60.0)).forEach { add(s / 60.0 to it) }
        }
    }
    private fun List<Pair<Double, AlertEvent>>.brief() = map { (m, e) -> "${e::class.simpleName} ${e.ride.line.number} $m" }

    @Test fun `a whole trip by timetable alerts for leaving, coming and getting off`() {
        val tracker = AlertTracker(AlertPlan(listOf(first, second), walk = Duration.ofMinutes(8)))
        val events = run(tracker, 0, 70)
        assertEquals(listOf("Leave 5 11.0", "Coming 5 15.0", "GetOff 5 36.0", "Coming 7 45.0", "GetOff 7 57.0"), events.brief())
        assertTrue(events.all { (it.second as? AlertEvent.Coming)?.arrival?.source != TimeSource.LIVE })
        assertTrue(tracker.finished)
    }

    @Test fun `a late vehicle moves every alert`() {
        val tracker = AlertTracker(AlertPlan(listOf(first), walk = Duration.ofMinutes(8)))
        val events = run(tracker, 1, 70) { t, now -> live(now, t.watchedStop?.time?.plusSeconds(600) ?: now) }
        assertEquals(listOf("Leave 5 21.0", "Coming 5 25.0", "GetOff 5 46.0"), events.brief())
        assertEquals(TimeSource.LIVE, (events[1].second as AlertEvent.Coming).arrival.source)
    }

    @Test fun `an early vehicle brings the alert forward`() {
        val events = run(AlertTracker(AlertPlan(listOf(first))), 1, 30) { _, now -> live(now, at(17.0)) }
        assertEquals("Coming 5 12.0", events.brief().first())
    }

    @Test fun `when live times stop, the last delay is kept and called an estimate`() {
        val tracker = AlertTracker(AlertPlan(listOf(first)))
        val events = run(tracker, 1, 60) { _, now -> if (now < at(10.0)) live(now, at(30.0)) else null }
        assertEquals(listOf("Coming 5 25.0", "GetOff 5 46.0"), events.brief())
        assertEquals(TimeSource.ESTIMATE, (events[0].second as AlertEvent.Coming).arrival.source)
    }

    @Test fun `an old answer and a vehicle that has not left are not live`() {
        val tracker = AlertTracker(AlertPlan(listOf(first)))
        tracker.update(at(5.0), live(at(3.0), at(30.0)), null)
        assertEquals(TimeSource.TIMETABLE, tracker.progress()!!.next.source)
        val early = AlertTracker(AlertPlan(listOf(first)))
        early.update(at(-5.0), live(at(-5.0), at(30.0)), null)
        assertEquals(TimeSource.TIMETABLE, early.progress()!!.next.source)
    }

    @Test fun `another trip of the same line is ignored`() {
        val other = first.copy(tripStart = at(-15.0))
        val events = run(AlertTracker(AlertPlan(listOf(first))), 1, 30) { _, now -> live(now, now.plusSeconds(60), other) }
        assertEquals("Coming 5 15.0", events.brief().first())
    }

    @Test fun `the location brings the alert forward, but not far too early`() {
        val near = first.warnAt!!.point
        val events = run(AlertTracker(AlertPlan(listOf(first))), 0, 60, me = { if (it > 32) near else null })
        assertEquals(32.2, events.last().first, .1)
        val wrong = run(AlertTracker(AlertPlan(listOf(first))), 0, 60, me = { near })
        assertEquals(26.0, wrong.last().first, .1)
    }

    @Test fun `an alert for one stop ends when the line has passed`() {
        val tracker = AlertTracker(AlertPlan(listOf(first.copy(alight = null, warnAt = null)), lead = Duration.ofMinutes(10)))
        assertEquals(listOf("Coming 5 10.0"), run(tracker, 0, 20).brief())
        assertFalse(tracker.finished)
        run(tracker, 20, 22)
        assertTrue(tracker.finished)
    }

    @Test fun `an alert that is set late comes at once`() {
        assertEquals(listOf("Leave 5 18.0", "Coming 5 18.0"), run(AlertTracker(AlertPlan(listOf(first), walk = Duration.ofMinutes(8))), 18, 19).brief())
    }

    @Test fun `a transfer that already left is reported once and ends the alerts`() {
        val tracker = AlertTracker(AlertPlan(listOf(first, second)))
        // The first vehicle is 15 minutes late, and nothing is known about the second.
        val events = run(tracker, 1, 80) { t, now -> if (t.ride == first) live(now, t.watchedStop!!.time.plusSeconds(900)) else null }
        assertEquals(listOf("Coming 5 30.0", "GetOff 5 51.0", "Missed 7 57.5"), events.brief())
        assertTrue(tracker.finished)
    }

    @Test fun `a transfer that is late as well is not missed`() {
        val events = run(AlertTracker(AlertPlan(listOf(first, second))), 1, 90) { t, now ->
            t.ride?.let { live(now, t.watchedStop!!.time.plusSeconds(900), it) }
        }
        assertEquals(listOf("Coming 5 30.0", "GetOff 5 51.0", "Coming 7 60.0", "GetOff 7 72.0"), events.brief())
    }

    @Test fun `after a restart no alert is repeated or lost`() {
        val plan = AlertPlan(listOf(first, second), Duration.ofMinutes(8))
        val events = mutableListOf<Pair<Double, AlertEvent>>()
        var saved: String? = null
        for (minute in 0..69) {
            val tracker = AlertTracker(plan, saved)
            events += run(tracker, minute, minute + 1)
            saved = tracker.save()
        }
        assertEquals(listOf("Leave 5 11.0", "Coming 5 15.0", "GetOff 5 36.0", "Coming 7 45.0", "GetOff 7 57.0"), events.brief())
    }

    @Test fun `the location is asked for only near the end of the ride`() {
        val tracker = AlertTracker(AlertPlan(listOf(first)))
        run(tracker, 0, 25)
        assertFalse(tracker.wantsLocation(at(25.0)))
        assertTrue(tracker.wantsLocation(at(26.0)))
    }

    @Test fun `a plan survives being stored`() {
        val plan = AlertPlan(listOf(first, second.copy(alight = null, warnAt = null)), Duration.ofMinutes(3), Duration.ofMinutes(10))
        assertEquals(plan, AlertPlan.parse(plan.toJson()))
    }
}
