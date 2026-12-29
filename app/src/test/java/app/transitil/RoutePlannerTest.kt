package app.transitil

import java.time.Duration
import app.transitil.data.LiveState
import app.transitil.data.StopArrivals
import app.transitil.data.leavingNow
import app.transitil.data.arriveAt
import app.transitil.data.Arrival
import app.transitil.data.ArrivalStatus
import app.transitil.data.GeoPoint
import app.transitil.data.Itinerary
import app.transitil.data.Leg
import app.transitil.data.TransitousRoutePlanner
import app.transitil.data.arrangeItineraries
import app.transitil.data.arrivalIn
import app.transitil.data.decodePolyline
import app.transitil.data.leaveAt
import app.transitil.data.minutesWith
import app.transitil.data.missesTransferAfter
import app.transitil.data.parsePlan
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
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

/** An invented answer in the format of the route service: walk, line 5, walk, line 5א, walk. It starts [minutes] after 07:58. */
fun planJson(minutes: Long = 5): String {
    val base = at("2027-01-05T07:58").plusSeconds(minutes * 60)
    fun t(m: Int) = base.plusSeconds(m * 60L).toString()
    fun stop(id: Int, name: String, lat: Double) = """"name":"$name","stopId":"il-Israel-MOT_$id","stopCode":"${4901 + id}","lat":$lat,"lon":34.8"""
    fun walk(a: Int, b: Int) = """{"mode":"WALK","startTime":"${t(a)}","endTime":"${t(b)}","distance":210.0,"from":{},"to":{},"legGeometry":{"points":"","precision":6}}"""
    fun ride(a: Int, b: Int, id: Int, number: String, from: String, to: String, middle: String) =
        """{"mode":"BUS","routeType":3,"routeId":"il-Israel-MOT_$id","routeShortName":"$number","agencyName":"בדיקה","headsign":"דוגמה_בית","cancelled":false,
        "startTime":"${t(a)}","endTime":"${t(b)}","tripFrom":{"scheduledDeparture":"${t(a - 10)}"},"tripTo":{"name":"בית"},
        "from":{$from},"to":{$to},"intermediateStops":[$middle],"legGeometry":{"points":"_p~iF~ps|U_ulLnnqC_mqNvxq`@","precision":5}}"""
    return """{"direct":[],"itineraries":[{"legs":[${walk(0, 3)},
        ${ride(3, 13, 10, "5", stop(100, "אלף", 32.0), stop(102, "בית", 32.008), "{" + stop(101, "בי''ס אמצע", 32.004) + ""","arrival":"${t(7)}"}""")},
        ${walk(13, 15)},${ride(18, 30, 12, "5א", stop(102, "בית", 32.008), stop(103, "רחוק", 32.5), "")},${walk(30, 34)}]}]}"""
}

fun plan(minutes: Long = 5) = parsePlan(planJson(minutes))

@RunWith(RobolectricTestRunner::class)
class RoutePlannerTest {
    private val trip = plan().single()

    private fun live(delay: Long, status: ArrivalStatus = ArrivalStatus.ON_TIME) =
        trip.rides[0].let { Arrival(it.line, it.start.plusSeconds(delay * 60), status, it.tripStart, delay.toInt()) }

    @Test fun `an answer is read with its rides, stops and times`() {
        assertEquals(34, trip.minutes)
        assertEquals(1, trip.transfers)
        assertEquals(9, trip.walkMinutes)
        val ride = trip.rides[0]
        assertEquals(listOf(100, 101, 102), ride.stops.map { it.id })
        assertEquals("בי\"ס אמצע", ride.stops[1].name)
        assertEquals("דוגמה, בית", ride.line.description)
        assertEquals(10, ride.line.routeId)
        assertEquals(ride.start.minusSeconds(600), ride.tripStart)
        assertEquals(3, ride.path.size)
    }

    @Test fun `a cancelled ride removes the trip`() {
        assertTrue(parsePlan(planJson().replaceFirst("\"cancelled\":false", "\"cancelled\":true")).isEmpty())
    }

    @Test fun `trains are asked for between stations, and never with buses`() = runTest {
        val server = MockWebServer().apply { start() }
        repeat(2) { server.enqueue(MockResponse(body = planJson())) }
        val planner = TransitousRoutePlanner(OkHttpClient(), server.url("/plan"))
        planner.planTrains(37358, 42286, at("2027-01-05T08:00"), false)
        val trains = server.takeRequest().url
        assertEquals("il-Israel-MOT_37358", trains.queryParameter("fromPlace"))
        assertEquals("RAIL", trains.queryParameter("transitModes"))
        planner.plan(GeoPoint(32.0, 34.8), GeoPoint(32.1, 34.9), at("2027-01-05T08:00"), false)
        assertFalse("RAIL" in server.takeRequest().url.queryParameter("transitModes")!!.split(","))
        server.close()
    }

    @Test fun `the time is sent in whole seconds`() {
        var sent: String? = null
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            sent = chain.request().url.queryParameter("time")
            throw IOException("not sent")
        }.build()
        val planner = TransitousRoutePlanner(http, "https://example.invalid/plan".toHttpUrl())
        val place = GeoPoint(32.0, 34.8)
        kotlinx.coroutines.runBlocking {
            runCatching { planner.plan(place, place, Instant.parse("2026-12-28T08:30:14.987654321Z"), false) }
        }
        assertEquals("2026-12-28T08:30:14Z", sent)
    }

    @Test fun `a walk without a known way stays, and says so`() {
        val walks = parsePlan(planJson().replaceFirst("\"mode\":\"WALK\"", "\"mode\":\"WALK\",\"cancelled\":true")).single().legs.filterIsInstance<Leg.Walk>()
        assertEquals(listOf(null, 210, 210), walks.map { it.meters })
    }

    @Test fun `polylines are decoded`() {
        val expected = listOf(GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95), GeoPoint(43.252, -126.453))
        decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5).zip(expected).forEach { (a, b) ->
            assertEquals(b.lat, a.lat, 1e-6)
            assertEquals(b.lon, a.lon, 1e-6)
        }
    }

    @Test fun `worse and past trips are left out and the order fits the question`() {
        fun walk(start: Long, end: Long) = Itinerary(listOf(Leg.Walk(Instant.ofEpochSecond(start * 60), Instant.ofEpochSecond(end * 60), emptyList(), 0)))
        val quick = walk(10, 20)
        val later = walk(30, 45)
        val worse = walk(9, 21)
        val gone = walk(1, 5)
        val all = listOf(later, worse, gone, quick, quick)
        assertEquals(listOf(quick, later), arrangeItineraries(all, false, Instant.ofEpochSecond(5 * 60)))
        assertEquals(listOf(later, quick), arrangeItineraries(all, true, Instant.ofEpochSecond(5 * 60)))
    }

    @Test fun `walking comes first only when it saves 45 minutes`() {
        // The ride leaves at [trip].start and arrives 34 minutes later. The walk has more walking, so neither replaces the other.
        fun walk(start: Instant, end: Instant) = Itinerary(listOf(Leg.Walk(start, end, emptyList(), 0)))
        fun first(walk: Itinerary, arriveBy: Boolean) = arrangeItineraries(listOf(walk, trip), arriveBy, Instant.EPOCH).also { assertEquals(2, it.size) }.first()
        val at44 = trip.end.minusSeconds(44 * 60)
        val at45 = trip.end.minusSeconds(45 * 60)
        assertEquals(trip, first(walk(at44.minusSeconds(1200), at44), false))
        val early = walk(at45.minusSeconds(1200), at45)
        assertEquals(early, first(early, false))
        val leave44 = trip.start.plusSeconds(44 * 60)
        val leave45 = trip.start.plusSeconds(45 * 60)
        assertEquals(trip, first(walk(leave44, leave44.plusSeconds(1200)), true))
        val late = walk(leave45, leave45.plusSeconds(1200))
        assertEquals(late, first(late, true))
        assertEquals(listOf(early), arrangeItineraries(listOf(early), false, Instant.EPOCH))
        // It stays on the list when there are many rides.
        val many = (0L..7).map { plan(it * 10).single() } + walk(at44.minusSeconds(1200), at44)
        assertEquals(6, arrangeItineraries(many, false, Instant.EPOCH).size)
        assertTrue(arrangeItineraries(many, false, Instant.EPOCH).last().rides.isEmpty())
    }

    @Test fun `live times belong to the same trip only`() {
        val ride = trip.rides[0]
        val other = live(0).copy(tripStart = ride.tripStart.plusSeconds(600))
        assertNull(ride.arrivalIn(listOf(other)))
        assertEquals(live(4), ride.arrivalIn(listOf(other, live(4))))
        assertEquals(live(4), ride.copy(line = ride.line.copy(routeId = 999)).arrivalIn(listOf(live(4))))
    }

    @Test fun `a late bus warns about the transfer`() {
        // Planned: off at 13, two minutes of walking, next ride at 18.
        assertFalse(trip.missesTransferAfter(trip.rides[0], live(3)))
        assertTrue(trip.missesTransferAfter(trip.rides[0], live(4)))
        assertFalse(trip.missesTransferAfter(trip.rides[0], live(4, ArrivalStatus.SCHEDULED)))
        assertFalse(trip.missesTransferAfter(trip.rides[1], live(30)))
    }

    @Test fun `the way moves with the live time of its first bus`() {
        assertEquals(trip.start.minusSeconds(120), trip.leaveAt(live(-2)))
        assertEquals(trip.start.plusSeconds(300), trip.leaveAt(live(5)))
        assertEquals(trip.start, trip.leaveAt(live(5, ArrivalStatus.SCHEDULED)))
        assertEquals(trip.start, trip.leaveAt(null))
        assertEquals(trip.minutes + 2, trip.minutesWith(live(-2)))
        assertEquals(trip.minutes - 5, trip.minutesWith(live(5)))
        // There is a transfer, so the second bus decides when the user arrives.
        assertEquals(trip.end, trip.arriveAt(live(5)))
        assertEquals(direct().end.plusSeconds(300), direct().arriveAt(live(5)))
    }

    /** Only the first ride of the sample, with a walk of [walk] minutes to it. */
    private fun direct(minutes: Long = 0, walk: Long = 3, to: Int = 102): Itinerary {
        val ride = trip.rides[0]
        val shift = Duration.ofMinutes(minutes)
        val start = ride.start.plus(shift)
        return Itinerary(listOf(
            Leg.Walk(start.minusSeconds(walk * 60), start, emptyList(), 200),
            ride.copy(start = start, end = ride.end.plus(shift), tripStart = ride.tripStart.plus(shift), sameStops = setOf(10, 77),
                stops = ride.stops.map { it.copy(time = it.time.plus(shift)) }.let { it.dropLast(1) + it.last().copy(id = to) }),
        ))
    }

    @Test fun `leaving now takes the first bus that can be reached, also a late one of another line`() {
        val ride = direct().rides[0]
        val now = direct().start.minusSeconds(120)
        val other = ride.line.copy(routeId = 77, number = "77")
        fun arrival(line: app.transitil.data.LineRef, minutes: Long, delay: Int, status: ArrivalStatus = ArrivalStatus.LATE): Arrival {
            val time = now.plusSeconds(minutes * 60)
            return Arrival(line, time, status, time.minusSeconds(delay * 60L + 600), delay)
        }
        val own = Arrival(ride.line, ride.start.plusSeconds(240), ArrivalStatus.LATE, ride.tripStart, 4)
        fun leave(vararg list: Arrival) = leavingNow(listOf(direct(), direct(8)), mapOf(100 to StopArrivals(100, list.toList(), LiveState.OK, now, now)), now)
        // One minute away is too near for three minutes of walking; four minutes away is not.
        val late = arrival(other, 4, 12)
        val best = leave(arrival(other, 1, 9), late, own).single()
        assertEquals("77", best.rides[0].line.number)
        assertEquals(late, best.rides[0].arrivalIn(listOf(late)))
        assertEquals(late.time, best.rides[0].start.plusSeconds(12 * 60))
        assertEquals(now.plusSeconds(60), best.leaveAt(late))
        assertEquals(late.time.plus(Duration.between(ride.start, ride.end)).plus(Duration.between(ride.end, direct().end)), best.arriveAt(late))
        // A line that goes another way cannot stand for this one.
        assertEquals(ride.line.number, leave(late.copy(line = other.copy(routeId = 78)), own).single().rides[0].line.number)
    }

    @Test fun `leaving now puts first the line that comes first, also one that cannot be caught`() {
        val now = direct().start
        fun way(minutes: Long, route: Int, to: Int) = direct(minutes, to = to).let { t ->
            Itinerary(t.legs.map { if (it is Leg.Ride) it.copy(line = it.line.copy(routeId = route, number = "$route", key = "$route"), routes = setOf(route), sameStops = setOf(route)) else it })
        }
        // Line 1 is nine minutes away and gets there first. Line 2 is at the stop now, and its next bus is much later.
        val first = way(9, 1, 555)
        val second = way(18, 2, 102)
        fun coming(route: Int, minutes: Long) = now.plusSeconds(minutes * 60).let {
            Arrival(first.rides[0].line.copy(routeId = route, number = "$route", key = "$route"), it, ArrivalStatus.LATE, it.minusSeconds(1800), 19)
        }
        fun order(vararg list: Arrival) = leavingNow(listOf(first, second), mapOf(100 to StopArrivals(100, list.toList(), LiveState.OK, now, now)), now).map { it.rides[0].line.number }
        assertEquals(listOf("2", "1"), order(coming(2, 0), coming(1, 9)))
        assertEquals(listOf("1", "2"), order(coming(1, 9), coming(2, 25)))
    }

    @Test fun `leaving now goes by the live time and not by the plan`() {
        val now = direct().start
        val near = direct()
        val far = direct(2, to = 555)
        fun arrivals(delay: Int) = mapOf(100 to StopArrivals(100, listOf(Arrival(near.rides[0].line, near.rides[0].start.plusSeconds(delay * 60L), ArrivalStatus.LATE, near.rides[0].tripStart, delay)), LiveState.OK, now, now))
        fun order(delay: Int) = leavingNow(listOf(near, far).map { t -> Itinerary(t.legs.map { if (it is Leg.Ride) it.copy(sameStops = emptySet()) else it }) }, arrivals(delay), now).map { it.rides[0].to.id }
        assertEquals(listOf(102, 555), order(1))
        assertEquals(listOf(555, 102), order(9))
    }

    @Test fun `routes that call at the same stops`() {
        val db = miniDb()
        assertTrue(10 in db.routesThrough(listOf(100, 101, 102)))
        assertTrue("a stop is missing", 10 !in db.routesThrough(listOf(100, 102)))
        assertTrue("the other direction", 10 !in db.routesThrough(listOf(102, 101, 100)))
    }

    @Test fun `other lines for the same ride come from the timetable`() {
        val db = miniDb()
        fun between(a: Int, b: Int) = db.linesBetween(a, b, at("2027-01-04T07:50"), at("2027-01-04T09:30")).map { it.routeId }
        assertEquals(listOf(10), between(100, 102))
        assertEquals(listOf(11), between(102, 100))
        assertTrue("no boarding later than the last trip", db.linesBetween(100, 102, at("2027-01-04T09:00"), at("2027-01-04T09:30")).isEmpty())
    }

    @Test fun `the question is sent in full and failures are not an empty list`() = runTest {
        MockWebServer().use { server ->
            server.start()
            val planner = TransitousRoutePlanner(OkHttpClient(), server.url("/plan"))
            server.enqueue(MockResponse(body = planJson()))
            assertEquals(1, planner.plan(GeoPoint(32.0, 34.8), GeoPoint(32.1, 34.9), at("2027-01-05T08:00"), true).size)
            val url = server.takeRequest().url
            assertEquals("32.00000,34.80000", url.queryParameter("fromPlace"))
            assertEquals("2027-01-05T06:00:00Z", url.queryParameter("time"))
            assertEquals("true", url.queryParameter("arriveBy"))
            for (bad in listOf(MockResponse(code = 500), MockResponse(body = "<html>"), MockResponse(body = "{}"), MockResponse(body = planJson().replace("WALK", "CAR")))) {
                server.enqueue(bad)
                assertTrue(runCatching { planner.plan(GeoPoint(32.0, 34.8), GeoPoint(32.1, 34.9), Instant.EPOCH, false) }.exceptionOrNull() is IOException)
            }
        }
    }
}
