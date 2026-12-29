package app.transitil.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.time.OffsetDateTime
import java.util.Locale

/** A stop on a ride. [id] is the stop's id in the timetable on the phone. */
data class RideStop(val id: Int?, val name: String, val code: String, val point: GeoPoint, val time: Instant)

sealed interface Leg {
    val start: Instant
    val end: Instant
    val path: List<GeoPoint>

    /** [meters] is null when no way through the streets is known, as to an underground platform. Then the time is a guess. */
    data class Walk(override val start: Instant, override val end: Instant, override val path: List<GeoPoint>, val meters: Int?) : Leg

    data class Ride(
        override val start: Instant, override val end: Instant, override val path: List<GeoPoint>,
        val line: LineRef,
        /** When the vehicle leaves its first stop. Finds the same trip in the timetable and among live vehicles. */
        val tripStart: Instant,
        /** From where the user gets on to where they get off, both included. */
        val stops: List<RideStop>,
        /** Other lines that make the same ride at about the same time. */
        val also: List<LineRef> = emptyList(),
        /** Every route that makes this ride within the hours around it, this one included. Its arrivals are worth showing. */
        val routes: Set<Int> = emptySet(),
        /** Those of [routes] that call at the very same stops, so that one can stand for the other. */
        val sameStops: Set<Int> = emptySet(),
        /** Nothing later to take instead, according to the timetable. */
        val isLast: Boolean = false,
    ) : Leg {
        val from get() = stops.first()
        val to get() = stops.last()
    }
}

data class Itinerary(val legs: List<Leg>) {
    val start: Instant get() = legs.first().start
    val end: Instant get() = legs.last().end
    val rides get() = legs.filterIsInstance<Leg.Ride>()
    val transfers get() = (rides.size - 1).coerceAtLeast(0)
    val walkMinutes get() = legs.filterIsInstance<Leg.Walk>().sumOf { Duration.between(it.start, it.end).toMinutes() }.toInt()
    val minutes get() = Duration.between(start, end).toMinutes().toInt()
}

/** Plans trips from door to door. Behind an interface so the provider can be replaced. */
interface RoutePlanner {
    /** Times come from timetables. Throws [IOException] when there is no usable answer; an empty list means no route. */
    suspend fun plan(from: GeoPoint, to: GeoPoint, time: Instant, arriveBy: Boolean): List<Itinerary>

    /** The same between two railway stations, by their ids in the timetable, and only by train. [plan] has no trains. */
    suspend fun planTrains(from: Int, to: Int, time: Instant, arriveBy: Boolean): List<Itinerary>
}

/** Terms: https://transitous.org/api/ */
class TransitousRoutePlanner(private val http: OkHttpClient, private val endpoint: HttpUrl) : RoutePlanner {
    override suspend fun plan(from: GeoPoint, to: GeoPoint, time: Instant, arriveBy: Boolean): List<Itinerary> {
        fun GeoPoint.text() = "%.5f,%.5f".format(Locale.ROOT, lat, lon)
        return ask(from.text(), to.text(), time, arriveBy, NO_TRAINS, 2700)
    }

    override suspend fun planTrains(from: Int, to: Int, time: Instant, arriveBy: Boolean) =
        ask("il-Israel-MOT_$from", "il-Israel-MOT_$to", time, arriveBy, "RAIL", 0).filter { it.rides.isNotEmpty() }

    private suspend fun ask(from: String, to: String, time: Instant, arriveBy: Boolean, modes: String, maxWalk: Int): List<Itinerary> {
        val url = endpoint.newBuilder()
            .addQueryParameter("fromPlace", from).addQueryParameter("toPlace", to).addQueryParameter("transitModes", modes)
            // With microseconds, as newer phones give, the service plans for a time hours away.
            .addQueryParameter("time", time.truncatedTo(ChronoUnit.SECONDS).toString()).addQueryParameter("arriveBy", arriveBy.toString())
            .addQueryParameter("numItineraries", "6").addQueryParameter("language", "he")
            // The default of 15 minutes finds nothing for places far from a stop.
            .addQueryParameter("maxPreTransitTime", "1800").addQueryParameter("maxPostTransitTime", "1800")
            .addQueryParameter("maxDirectTime", maxWalk.toString())
            // Metres a second. The default is slow, and calls buses unreachable that people do catch.
            .addQueryParameter("pedestrianSpeed", "1.35").build()
        val response = http.newCall(Request.Builder().url(url).build()).await()
        return withContext(Dispatchers.IO) {
            response.use {
                if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                try {
                    parsePlan(it.body.string())
                } catch (e: JSONException) {
                    throw IOException("unexpected answer", e)
                } catch (e: DateTimeException) {
                    throw IOException("unexpected time", e)
                }
            }
        }
    }
}

private const val NO_TRAINS = "BUS,COACH,TRAM,SUBWAY,FERRY,FUNICULAR,AERIAL_LIFT,CABLE_CAR,ODM,RIDE_SHARING,OTHER"

private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
private fun JSONObject.time(key: String): Instant = OffsetDateTime.parse(getString(key)).toInstant()
private fun JSONObject.name() = getString("name").replace("''", "\"")

internal fun parsePlan(json: String): List<Itinerary> {
    val answer = JSONObject(json)
    return (answer.getJSONArray("itineraries").objects() + answer.optJSONArray("direct")?.objects().orEmpty()).mapNotNull { item ->
        val legs = item.getJSONArray("legs").objects()
        if (legs.isEmpty() || legs.any { it.has("routeId") && it.optBoolean("cancelled") }) null else Itinerary(legs.map(::parseLeg))
    }
}

private fun parseLeg(leg: JSONObject): Leg {
    val start = leg.time("startTime")
    val end = leg.time("endTime")
    val path = leg.optJSONObject("legGeometry")?.let { decodePolyline(it.getString("points"), it.optInt("precision", 6)) }.orEmpty()
    if (!leg.has("routeId")) {
        if (leg.getString("mode") != "WALK") throw JSONException("unknown way to travel")
        // Marked as cancelled, a walk only means that no way was found for it.
        val known = leg.has("distance") && !leg.optBoolean("cancelled")
        return Leg.Walk(start, end, path, if (known) leg.getDouble("distance").toInt() else null)
    }
    fun stop(place: JSONObject, time: Instant) = RideStop(
        place.optString("stopId").substringAfterLast('_').toIntOrNull(), place.name(), place.optString("stopCode"),
        GeoPoint(place.getDouble("lat"), place.getDouble("lon")), time,
    )
    val mode = Mode.of(leg.getInt("routeType"))
    val last = leg.optJSONObject("tripTo")?.name().orEmpty()
    // The sign of a train is only its number, so its last station is shown instead.
    val sign = if (mode == Mode.RAIL) "" else leg.optString("headsign").replace("''", "\"").replace("_", ", ")
    return Leg.Ride(
        start, end, path,
        LineRef(leg.getString("routeId").substringAfterLast('_').toIntOrNull() ?: -1, leg.optString("routeShortName"), mode, leg.optString("agencyName"), sign.ifEmpty { last }),
        leg.optJSONObject("tripFrom")?.time("scheduledDeparture") ?: start,
        listOf(stop(leg.getJSONObject("from"), start)) +
            leg.optJSONArray("intermediateStops")?.objects().orEmpty().map { stop(it, it.time("arrival")) } +
            stop(leg.getJSONObject("to"), end),
    )
}

/** Google's encoded polyline format. */
internal fun decodePolyline(text: String, precision: Int): List<GeoPoint> {
    var i = 0
    fun next(): Long {
        var result = 0L
        var shift = 0
        while (i < text.length) {
            val b = text[i++].code - 63
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) break
        }
        return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
    }
    val scale = Math.pow(10.0, precision.toDouble())
    var lat = 0L
    var lon = 0L
    val out = ArrayList<GeoPoint>()
    while (i < text.length) {
        lat += next()
        lon += next()
        out += GeoPoint(lat / scale, lon / scale)
    }
    return out
}

/**
 * Leaves out trips that already left and trips that are worse than another in every way, then puts the best first:
 * the earliest arrival, or the latest departure when there is a time to arrive by.
 * Walking all the way comes after the rides, unless it saves at least [WALK_FIRST] over the best of them.
 */
fun arrangeItineraries(all: List<Itinerary>, arriveBy: Boolean, notBefore: Instant): List<Itinerary> {
    fun Itinerary.cost() = listOf(-start.epochSecond, end.epochSecond, transfers.toLong(), walkMinutes.toLong())
    val possible = all.filter { it.start >= notBefore }.distinctBy { i -> i.cost() to i.rides.map { it.line.routeId } }
    val useful = possible.filter { a ->
        possible.none { b -> b !== a && b.cost() != a.cost() && b.cost().zip(a.cost()).all { (x, y) -> x <= y } }
    }
    val order = if (arriveBy) compareByDescending<Itinerary> { it.start }.thenBy { it.end } else compareBy<Itinerary> { it.end }.thenByDescending { it.start }
    val (rides, walks) = useful.sortedWith(order.thenBy { it.transfers }).partition { it.rides.isNotEmpty() }
    val ride = rides.firstOrNull() ?: return walks.take(6)
    val walk = walks.firstOrNull() ?: return rides.take(6)
    val saved = if (arriveBy) Duration.between(ride.start, walk.start) else Duration.between(walk.end, ride.end)
    return if (saved >= WALK_FIRST) listOf(walk) + rides.take(5) else rides.take(5) + walk
}

private val WALK_FIRST = Duration.ofMinutes(45)

/** The last ways to go before the end of the day, latest first. Walking has no last departure. */
fun lastItineraries(all: List<Itinerary>, notBefore: Instant): List<Itinerary> =
    arrangeItineraries(all.filter { it.rides.isNotEmpty() }, true, notBefore).take(4)

/** Whether the ride begins so soon that the vehicles coming right now matter for it. */
private fun Itinerary.isSoon(now: Instant) = start <= now.plusSeconds(3600)

/**
 * Arrivals at the start of [ride], by line. For a first ride that begins soon these are the nearest ones, even if the walk is too long
 * to catch them. Before a transfer only those after getting there count.
 */
fun Itinerary.arrivalsFor(ride: Leg.Ride, arrivals: List<Arrival>, now: Instant): List<List<Arrival>> {
    val there = legs.getOrNull(legs.indexOf(ride) - 1)?.end ?: ride.start
    val from = if (ride == rides.first() && isSoon(now)) Instant.MIN else maxOf(now, there)
    val own = ride.arrivalIn(arrivals)
    return byLine(arrivals.filter { it === own || it.line.routeId in ride.routes && it.time >= from }).take(4)
}

/**
 * For leaving now: every way to go once, on the first vehicle that can be reached. The way whose line comes to its stop first is first,
 * also when that vehicle is too near to catch: the user asked for this order.
 * The planner knows only the timetable. It misses a late bus that has not come yet, and orders by times that are no longer true.
 */
fun leavingNow(trips: List<Itinerary>, arrivals: Map<Int, StopArrivals>, now: Instant): List<Itinerary> {
    fun Itinerary.at() = arrivals[rides.firstOrNull()?.from?.id]
    fun Itinerary.arrival() = arriveAt(at()?.let { rides.first().arrivalIn(it.arrivals) })
    val (soon, later) = trips.filter { it.rides.isNotEmpty() }.partition { it.isSoon(now) }
    val rides = soon.map { trip -> trip.at()?.let { trip.onNextVehicle(it.arrivals, it.now) } ?: trip }
        .sortedWith(compareBy({ it.nearest(arrivals, now) }, { it.arrival() }))
        // The later times of the same lines are on the card of the first.
        .distinctBy { trip -> trip.rides.singleOrNull()?.let { it.from.id to it.to.id } ?: trip }
    val walks = trips.filter { it.rides.isEmpty() }
    return if (trips.firstOrNull()?.rides?.isEmpty() == true) walks + rides + later else rides + later + walks
}

/** When the first vehicle that fits comes to the first stop. It is the first one on the card. */
private fun Itinerary.nearest(arrivals: Map<Int, StopArrivals>, now: Instant): Instant {
    val at = arrivals[rides.first().from.id] ?: return rides.first().start
    return arrivalsFor(rides.first(), at.arrivals, at.now).minOfOrNull { it.first().time } ?: rides.first().start
}

/** The same direct ride on the first vehicle the user can reach, live or planned. Its times are those of the timetable for it. */
private fun Itinerary.onNextVehicle(arrivals: List<Arrival>, now: Instant): Itinerary {
    val ride = rides.singleOrNull() ?: return this
    val walk = Duration.between(start, ride.start)
    val own = ride.arrivalIn(arrivals)
    // Walks are given in whole minutes, rounded up.
    val reach = now.plus(walk).minusSeconds(60)
    val next = arrivals.filter { it === own || it.line.routeId in ride.sameStops && (!it.isLive || it.delayMinutes != null) }
        .filter { it.time >= reach }.minByOrNull { it.time } ?: return this
    if (next === own) return this
    val planned = next.time.minusSeconds(60L * (next.delayMinutes ?: 0))
    val shift = Duration.between(ride.start, planned)
    return Itinerary(legs.map { leg ->
        when (leg) {
            is Leg.Walk -> leg.copy(start = leg.start.plus(shift), end = leg.end.plus(shift))
            is Leg.Ride -> leg.copy(
                start = planned, end = leg.end.plus(shift), line = next.line, tripStart = next.tripStart, isLast = next.isLast,
                stops = leg.stops.map { it.copy(time = it.time.plus(shift)) },
            )
        }
    })
}

/** The arrival of this very trip among those at the stop where the ride begins. */
fun Leg.Ride.arrivalIn(arrivals: List<Arrival>): Arrival? = arrivals.firstOrNull {
    Duration.between(it.tripStart, tripStart).abs() < Duration.ofMinutes(1) &&
        (it.line.routeId == line.routeId || line.number.isNotEmpty() && it.line.number == line.number && it.line.agency == line.agency)
}

/** True when a late vehicle would reach the transfer after the next one is planned to leave. */
fun Itinerary.missesTransferAfter(ride: Leg.Ride, live: Arrival?): Boolean {
    if (live == null || !live.isLive) return false
    val next = rides.getOrNull(rides.indexOf(ride) + 1) ?: return false
    val walk = legs.subList(legs.indexOf(ride) + 1, legs.indexOf(next)).sumOf { Duration.between(it.start, it.end).seconds }
    return ride.end.plus(Duration.between(ride.start, live.time)).plusSeconds(walk) > next.start
}

/** The whole way in minutes, counted from [leaveAt] so that it fits the times shown next to it. */
fun Itinerary.minutesWith(live: Arrival?): Int = Duration.between(leaveAt(live), arriveAt(live)).toMinutes().toInt()

/** How much later than planned a ride runs, by its live time at the stop where it begins. Its later stops are an estimate by this. */
fun Leg.Ride.lateBy(live: Arrival?): Duration = if (live != null && live.isLive) Duration.between(start, live.time) else Duration.ZERO

private fun Itinerary.shift(live: Arrival?): Duration =
    rides.firstOrNull()?.lateBy(live) ?: Duration.ZERO

/** When to leave for the first ride, by its live time when there is one. */
fun Itinerary.leaveAt(live: Arrival?): Instant = start.plus(shift(live))

/** When the user gets there. After a transfer the next vehicle decides, so only a direct ride moves with its live time. */
fun Itinerary.arriveAt(live: Arrival?): Instant = if (rides.size == 1) end.plus(shift(live)) else end
