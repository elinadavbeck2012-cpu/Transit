package app.transitil

import app.transitil.data.Arrival
import app.transitil.data.ArrivalStatus
import app.transitil.data.ArrivalsWatcher
import app.transitil.data.GeoPoint
import app.transitil.data.GinzburgRealtime
import app.transitil.data.IsraelZone
import app.transitil.data.LineRef
import app.transitil.data.LiveSnapshot
import app.transitil.data.LiveState
import app.transitil.data.LiveVehicle
import app.transitil.data.Mode
import app.transitil.data.OffRouteDetector
import app.transitil.data.RealtimeSource
import app.transitil.data.RequestBudget
import app.transitil.data.SlipDetector
import app.transitil.data.StopArrivals
import app.transitil.data.keepDue
import app.transitil.data.mergeArrivals
import app.transitil.data.parseLive
import app.transitil.data.parsePosition
import app.transitil.data.serviceDayStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

fun at(text: String): Instant = LocalDateTime.parse(text).atZone(IsraelZone).toInstant()

/** 2027-01-04 is a Monday. All vehicles and times here are invented. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ArrivalsTest {
    private val db = miniDb()
    private val eight = at("2027-01-04T08:00")

    private fun bus(expected: Instant, start: Instant = eight, route: Int = 10, number: String = "5", journey: String = "j", agency: String = "בדיקה") =
        LiveVehicle(journey, "1234567", LineRef(route, number, Mode.BUS, agency, "דוגמה"), start, expected)

    private fun merge(now: Instant, vararg vehicles: LiveVehicle, checked: Instant = now, slipping: Set<String> = emptySet(), off: Set<String> = emptySet()) =
        mergeArrivals(db.upcoming(101, now), LiveSnapshot(checked, vehicles.toList()), now, slipping, off)

    // Timetable

    @Test fun `departures use the time at the stop and skip where boarding is not allowed`() {
        val found = db.departures(101, at("2027-01-04T07:00"), at("2027-01-04T12:00"))
        assertEquals(listOf(at("2027-01-04T08:04"), at("2027-01-04T09:05")), found.map { it.time })
        assertEquals(eight, found[0].tripStart)
        assertEquals("the end of line 5 is the start of the way back", listOf(11), db.departures(200, at("2027-01-04T07:00"), at("2027-01-04T12:00")).filter { it.canBoard }.map { it.line.routeId })
    }

    @Test fun `a trip after midnight belongs to the day before`() {
        // 25:10 on Thursday runs on Friday at 01:10, although line 5 does not run on Friday.
        assertEquals(listOf(at("2027-01-08T01:10")), db.departures(100, at("2027-01-08T00:00"), at("2027-01-08T12:00")).map { it.time })
        // And nothing runs early on Sunday, because that would be a Saturday trip.
        assertTrue(db.departures(100, at("2027-01-10T00:00"), at("2027-01-10T07:00")).isEmpty())
        assertEquals(listOf(at("2027-01-07T08:00"), at("2027-01-08T01:10")), db.timesOn(LocalDate.of(2027, 1, 7), 100, setOf(10)))
    }

    @Test fun `nothing is shown outside the dates of the timetable`() {
        assertTrue(db.upcoming(100, at("2027-02-10T07:00")).isEmpty())
        assertTrue(db.timesOn(LocalDate.of(2026, 12, 31), 100, setOf(10)).isEmpty())
    }

    @Test fun `on Shabbat the next trips are looked for beyond today`() {
        val next = db.upcoming(101, at("2027-01-09T06:00")).filter { it.time > at("2027-01-09T06:00") }
        assertEquals(at("2027-01-10T08:04"), next.first().time)
    }

    @Test fun `service day follows the clock change`() {
        // The clock moves forward on Friday 26 March 2027 at 02:00 and back on Sunday 31 October 2027.
        for (day in listOf(LocalDate.of(2027, 3, 26), LocalDate.of(2027, 10, 31), LocalDate.of(2027, 1, 4)))
            assertEquals(day.atTime(8, 0).atZone(IsraelZone).toInstant(), serviceDayStart(day).plusSeconds(8 * 3600))
    }

    // Joining with live vehicles

    @Test fun `statuses follow the delay`() {
        val now = at("2027-01-04T08:02")
        fun status(expected: String) = merge(now, bus(at("2027-01-04T$expected"))).first { it.line.routeId == 10 }
        assertEquals(ArrivalStatus.ON_TIME to 0, status("08:04").let { it.status to it.delayMinutes })
        assertEquals(ArrivalStatus.ON_TIME to 2, status("08:06").let { it.status to it.delayMinutes })
        assertEquals(ArrivalStatus.LATE to 3, status("08:07").let { it.status to it.delayMinutes })
        assertEquals(ArrivalStatus.ON_TIME to -2, status("08:02").let { it.status to it.delayMinutes })
        assertEquals("the trip is not listed twice", 1, merge(now, bus(at("2027-01-04T08:04"))).count { it.time < at("2027-01-04T09:00") })
    }

    @Test fun `off route is stronger than late, and slipping counts as late`() {
        val now = at("2027-01-04T08:02")
        val late = bus(at("2027-01-04T08:10"))
        assertEquals(ArrivalStatus.OFF_ROUTE, merge(now, late, slipping = setOf("j"), off = setOf("j")).first().status)
        assertEquals(ArrivalStatus.LATE, merge(now, bus(at("2027-01-04T08:05")), slipping = setOf("j")).first().status)
    }

    @Test fun `a vehicle that has not left is shown by the timetable`() {
        val now = at("2027-01-04T07:50")
        val first = merge(now, bus(at("2027-01-04T08:15"))).first()
        assertEquals(ArrivalStatus.SCHEDULED to at("2027-01-04T08:04"), first.status to first.time)
        val unknown = merge(now, bus(at("2027-01-04T08:01"), start = at("2027-01-04T07:58"), number = "77", route = 77)).first()
        assertFalse(unknown.isLive)
    }

    @Test fun `old live data is not shown as live`() {
        val checked = at("2027-01-04T08:00:10")
        val vehicle = bus(at("2027-01-04T08:06"))
        assertTrue(merge(checked.plusSeconds(90), vehicle, checked = checked).first().isLive)
        val stale = merge(checked.plusSeconds(91), vehicle, checked = checked).first()
        assertEquals(ArrivalStatus.SCHEDULED to at("2027-01-04T08:04"), stale.status to stale.time)
    }

    @Test fun `a bus that should be here now stays until its last check is too old`() {
        val seen = at("2027-01-04T08:06:50")
        val vehicle = bus(at("2027-01-04T08:07"))
        val before = LiveSnapshot(seen, listOf(vehicle, bus(at("2027-01-04T08:30"), journey = "far")))
        val gone = keepDue(before, LiveSnapshot(seen.plusSeconds(30), emptyList()))
        assertEquals("one that was far away is not kept", listOf("j"), gone.vehicles.map { it.journey })
        fun shown(after: Long, live: LiveSnapshot) = mergeArrivals(db.upcoming(101, seen), live, seen.plusSeconds(after)).firstOrNull { it.isLive }
        assertTrue(shown(30, gone)!!.isDue)
        val again = keepDue(gone, LiveSnapshot(seen.plusSeconds(60), emptyList()))
        assertTrue(shown(90, again)!!.isDue)
        assertNull(shown(91, again))
        assertTrue(keepDue(again, LiveSnapshot(seen.plusSeconds(1860), emptyList())).vehicles.isEmpty())
        // Listed again with a later time, it is an ordinary arrival.
        val back = keepDue(gone, LiveSnapshot(seen.plusSeconds(60), listOf(vehicle.copy(expected = at("2027-01-04T08:09")))))
        assertEquals(listOf(null), back.vehicles.map { it.lastSeen })
    }

    @Test fun `a bus that came early and left does not come back at its planned time`() {
        // Planned for 08:04, it came at 08:01.
        val seen = at("2027-01-04T08:00:50")
        var live = LiveSnapshot(seen, listOf(bus(at("2027-01-04T08:01"))))
        repeat(4) { live = keepDue(live, LiveSnapshot(live.checkedAt.plusSeconds(30), emptyList())) }
        val now = seen.plusSeconds(120)
        assertEquals("without it, the trip would be there", at("2027-01-04T08:04"), mergeArrivals(db.upcoming(101, now), null, now).first().time)
        assertEquals(at("2027-01-04T09:05"), mergeArrivals(db.upcoming(101, now), live, now).first().time)
    }

    @Test fun `a very late vehicle still finds its trip, and a changed route id does too`() {
        val now = at("2027-01-04T08:50")
        assertEquals(51, merge(now, bus(at("2027-01-04T08:55"))).first().delayMinutes)
        assertEquals(10, merge(at("2027-01-04T08:02"), bus(at("2027-01-04T08:04"), route = 999)).first().line.routeId)
    }

    @Test fun `a vehicle missing from the timetable is live without a delay`() {
        val found = merge(at("2027-01-04T08:02"), bus(at("2027-01-04T08:03"), route = 77, number = "77")).first()
        assertEquals(ArrivalStatus.ON_TIME, found.status)
        assertNull(found.delayMinutes)
    }

    @Test fun `a live vehicle that ends its trip here is not offered`() {
        val now = at("2027-01-04T08:05")
        val vehicle = bus(at("2027-01-04T08:11"))
        val found = mergeArrivals(db.upcoming(200, now), LiveSnapshot(now, listOf(vehicle)), now)
        assertEquals(listOf(11), found.map { it.line.routeId }.distinct())
    }

    @Test fun `slipping needs two minutes and is forgotten when the prediction holds`() {
        val slips = SlipDetector()
        fun check(expected: String) = slips.update(LiveSnapshot(eight, listOf(bus(at("2027-01-04T$expected")))))
        assertTrue(check("08:10").isEmpty())
        assertTrue(check("08:11").isEmpty())
        assertEquals(setOf("j"), check("08:12"))
        repeat(3) { check("08:12") }
        assertTrue(check("08:12").isEmpty())
    }

    @Test fun `off route needs two far positions and clears only when close`() {
        val detector = OffRouteDetector()
        detector.update("j", 400.0)
        assertTrue(detector.journeys.isEmpty())
        detector.update("j", 20.0)
        detector.update("j", 400.0)
        assertTrue("one odd position in the middle", detector.journeys.isEmpty())
        detector.update("j", 300.0)
        assertEquals(setOf("j"), detector.journeys)
        detector.update("j", 120.0)
        assertEquals(setOf("j"), detector.journeys)
        detector.update("j", 60.0)
        assertTrue(detector.journeys.isEmpty())
    }

    @Test fun `distance to a path is measured to its segments`() {
        val path = listOf(GeoPoint(32.0, 34.8), GeoPoint(32.1, 34.8))
        assertEquals(944.0, GeoPoint(32.05, 34.81).metersToPath(path), 5.0)
        assertEquals(1105.7, GeoPoint(31.99, 34.8).metersToPath(path), 5.0)
    }

    // The outside service

    private val answer = """{"response_time":"2027-01-04T08:02:00","incoming_routes":[
        {"eta":4,"plate_number":"1234567","route":{"id":10,"agency":{"name":"בדיקה"},"short_name":"5","to_stop_name":"בית","to_city":"דוגמה","type":3},
         "dated_vehicle_journey_ref":"1","data_frame_ref":"2027-01-04","origin_aimed_departure_time":"2027-01-04T08:00:00+02:00","aimed_arrival_time":null,"expected_arrival_time":"2027-01-04T08:06:00+02:00"},
        {"eta":4,"plate_number":"7654321","route":{"id":10,"agency":{"name":"בדיקה"},"short_name":"5","to_stop_name":"בית","to_city":"דוגמה","type":3},
         "dated_vehicle_journey_ref":"1","data_frame_ref":"2027-01-04","origin_aimed_departure_time":"2027-01-04T08:00:00+02:00","aimed_arrival_time":null,"expected_arrival_time":"2027-01-04T08:09:00+02:00"},
        {"eta":4,"plate_number":null,"route":{"id":20,"agency":null,"short_name":null,"to_stop_name":"תחנת דרום","to_city":null,"type":2},
         "dated_vehicle_journey_ref":"101","data_frame_ref":"2027-01-04","origin_aimed_departure_time":"2027-01-04T07:00:00+02:00","aimed_arrival_time":null,"expected_arrival_time":null}]}"""

    @Test fun `answers are read with repeats and missing times left out`() {
        val vehicle = parseLive(answer, eight).vehicles.single()
        assertEquals(at("2027-01-04T08:06"), vehicle.expected)
        assertEquals("דוגמה, בית", vehicle.line.description)
        assertEquals("1234567", vehicle.plate)
    }

    @Test fun `positions that cannot be real are unknown`() {
        fun json(lat: String, lon: String) = """{"result":{"structuredContent":{"Latitude":$lat,"Longitude":$lon},"isError":false}}"""
        assertEquals(GeoPoint(32.0, 34.8), parsePosition(json("32.0", "34.8")))
        assertNull(parsePosition(json("0", "0")))
        assertNull(parsePosition("""{"result":{"isError":true,"content":[]}}"""))
        assertNull(parsePosition("""{"error":{"code":1}}"""))
    }

    @Test fun `requests carry only the stop and the vehicle, and failures are not an empty list`() = runTest {
        MockWebServer().use { server ->
            server.start()
            val source = GinzburgRealtime(OkHttpClient(), server.url("/il"))
            server.enqueue(MockResponse(body = answer))
            assertEquals(1, source.arrivals(5002).vehicles.size)
            assertEquals("/il/siri/get_routes_for_stop/5002", server.takeRequest().url.encodedPath)
            for (bad in listOf(MockResponse(code = 429), MockResponse(body = "<html>"), MockResponse(body = "{}"))) {
                server.enqueue(bad)
                assertTrue(runCatching { source.arrivals(5002) }.exceptionOrNull() is IOException)
            }
            server.enqueue(MockResponse(body = """{"result":{"structuredContent":{"Latitude":32.0,"Longitude":34.8}}}"""))
            assertEquals(GeoPoint(32.0, 34.8), source.position(bus(eight), 5002))
        }
    }

    @Test fun `the request limit keeps room for arrivals`() {
        var now = eight
        val budget = RequestBudget(28) { now }
        assertEquals(18, (1..40).count { budget.take(keep = 10) })
        assertEquals(10, (1..40).count { budget.take() })
        now = now.plusSeconds(60)
        assertTrue(budget.take())
    }

    // Following a stop

    private class FakeSource(var answer: () -> LiveSnapshot, var position: GeoPoint? = null) : RealtimeSource {
        var checks = 0
        override suspend fun arrivals(stopCode: Int) = answer().also { checks++ }
        override suspend fun position(vehicle: LiveVehicle, stopCode: Int) = position
    }

    private fun TestScope.follow(source: RealtimeSource, start: Instant, refresh: MutableSharedFlow<Unit> = MutableSharedFlow()): MutableList<StopArrivals> {
        val seen = mutableListOf<StopArrivals>()
        val watcher = ArrivalsWatcher(source) { start.plusMillis(currentTime) }
        backgroundScope.launch { watcher.watch(db, db.stop(101)!!, refresh, true).toList(seen) }
        runCurrent()
        return seen
    }

    @Test fun `a stop is checked every half minute and at once on request`() = runTest {
        val start = at("2027-01-04T08:01")
        val source = FakeSource({ LiveSnapshot(start.plusMillis(currentTime), listOf(bus(at("2027-01-04T08:08")))) })
        val refresh = MutableSharedFlow<Unit>()
        val seen = follow(source, start, refresh)
        assertEquals("the timetable is shown before the first answer", LiveState.CHECKING, seen.first().live)
        assertEquals(ArrivalStatus.LATE, seen.last().arrivals.first().status)
        advanceTimeBy(61_000)
        assertEquals(3, source.checks)
        refresh.emit(Unit)
        runCurrent()
        assertEquals(4, source.checks)
    }

    @Test fun `when the source fails the last answer fades into the timetable`() = runTest {
        val start = at("2027-01-04T08:01")
        val source = FakeSource({ LiveSnapshot(start, listOf(bus(at("2027-01-04T08:08")))) })
        val seen = follow(source, start)
        source.answer = { throw IOException("down") }
        advanceTimeBy(60_000)
        assertEquals(LiveState.UNAVAILABLE, seen.last().live)
        assertTrue(seen.last().arrivals.first().isLive)
        advanceTimeBy(50_000)
        assertTrue(seen.last().arrivals.none(Arrival::isLive))
        assertEquals(at("2027-01-04T08:04"), seen.last().arrivals.first().time)
    }

    @Test fun `a vehicle far from its route turns red and recovers`() = runTest {
        val start = at("2027-01-04T08:01")
        val source = FakeSource({ LiveSnapshot(start.plusMillis(currentTime), listOf(bus(at("2027-01-04T08:08")))) }, GeoPoint(32.002, 34.81))
        val seen = follow(source, start)
        assertEquals(ArrivalStatus.LATE, seen.last().arrivals.first().status)
        advanceTimeBy(31_000)
        assertEquals(ArrivalStatus.OFF_ROUTE, seen.last().arrivals.first().status)
        source.position = GeoPoint(32.002, 34.8)
        advanceTimeBy(30_000)
        assertEquals(ArrivalStatus.LATE, seen.last().arrivals.first().status)
    }

    @Test fun `the place of a vehicle is known until it grows old`() = runTest {
        val start = at("2027-01-04T08:01")
        val here = GeoPoint(32.002, 34.8)
        val source = FakeSource({ LiveSnapshot(start.plusMillis(currentTime), listOf(bus(at("2027-01-04T08:08")))) }, here)
        val seen = follow(source, start)
        val journey = seen.last().arrivals.first().vehicle!!.journey
        assertEquals(mapOf(journey to here), seen.last().positions)
        source.position = null
        advanceTimeBy(80_000)
        assertEquals(here, seen.last().positions[journey])
        advanceTimeBy(30_000)
        assertTrue(seen.last().positions.isEmpty())
    }

    @Test fun `with one line open only its vehicles are asked for`() = runTest {
        val start = at("2027-01-04T08:01")
        val source = FakeSource({ LiveSnapshot(start.plusMillis(currentTime), listOf(bus(at("2027-01-04T08:08")))) }, GeoPoint(32.002, 34.8))
        val seen = mutableListOf<StopArrivals>()
        val watcher = ArrivalsWatcher(source) { start.plusMillis(currentTime) }
        backgroundScope.launch { watcher.watch(db, db.stop(101)!!, MutableSharedFlow(), true, "another line").toList(seen) }
        runCurrent()
        assertTrue(seen.last().arrivals.first().isLive)
        assertTrue(seen.last().positions.isEmpty())
    }
}
