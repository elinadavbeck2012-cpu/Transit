package app.transitil.data

import java.time.Duration
import java.time.Instant

/** A trip that calls at a stop according to the timetable. */
data class Departure(
    val line: LineRef,
    /** When the trip leaves its first stop. */
    val tripStart: Instant,
    /** When it calls at the stop that was asked about. */
    val time: Instant,
    val shapeId: Int?,
    val platform: String,
    /** False where the trip only lets people off, as at its last stop. */
    val canBoard: Boolean = true,
    /** No later trip of this line leaves here before the next morning. */
    val isLast: Boolean = false,
)

enum class ArrivalStatus { ON_TIME, LATE, OFF_ROUTE, SCHEDULED }

data class Arrival(
    val line: LineRef,
    val time: Instant,
    val status: ArrivalStatus,
    val tripStart: Instant,
    /** Minutes behind the timetable, negative when early. Null when the timetable does not have this trip. */
    val delayMinutes: Int? = null,
    val platform: String = "",
    val vehicle: LiveVehicle? = null,
    val shapeId: Int? = null,
    val isLast: Boolean = false,
) {
    val isLive get() = status != ArrivalStatus.SCHEDULED
    /** No longer listed by the live source, because it should be at the stop. */
    val isDue get() = isLive && vehicle?.lastSeen != null
}

/** After this long without a new answer a live time is no longer shown as live. */
val LIVE_MAX_AGE: Duration = Duration.ofSeconds(90)
internal const val LATE_MINUTES = 3
/** How long after its minute began a live vehicle is still shown as coming now. */
private val DUE: Duration = Duration.ofMinutes(3)
private val REMEMBERED: Duration = Duration.ofMinutes(30)

/**
 * The source gives whole minutes, and drops a vehicle as soon as its minute begins, although it may still be on the way to the stop.
 * Such a vehicle stays until what is known about it is too old. After that it is only remembered, so that a trip that ran early
 * does not come back at its planned time. One that disappears while still far away is not kept.
 */
fun keepDue(before: LiveSnapshot?, fresh: LiveSnapshot): LiveSnapshot {
    val listed = fresh.vehicles.mapTo(HashSet()) { it.journey }
    val due = before?.vehicles.orEmpty().filter { it.journey !in listed && it.expected <= fresh.checkedAt.plusSeconds(30) }
        .map { if (it.lastSeen == null) it.copy(lastSeen = before!!.checkedAt) else it }
        .filter { Duration.between(it.lastSeen, fresh.checkedAt) <= REMEMBERED }
    return fresh.copy(vehicles = fresh.vehicles + due)
}

/**
 * Joins the timetable with what the live source says.
 * A trip is live only if its vehicle has already left: before that the source merely repeats a plan.
 * A vehicle that disappears from the source while still far away is not taken to have arrived; its trip returns to the timetable time.
 */
fun mergeArrivals(
    scheduled: List<Departure>, live: LiveSnapshot?, now: Instant,
    slipping: Set<String> = emptySet(), offRoute: Set<String> = emptySet(),
): List<Arrival> {
    val fresh = live?.takeIf { Duration.between(it.checkedAt, now) <= LIVE_MAX_AGE }
    val left = scheduled.toMutableList()
    val out = mutableListOf<Arrival>()
    for (vehicle in fresh?.vehicles.orEmpty()) {
        fun sameStart(d: Departure) = Duration.between(d.tripStart, vehicle.tripStart).abs() < Duration.ofMinutes(1)
        // The same trip may call twice on a loop; the closest call is the one meant.
        fun closest(list: List<Departure>) = list.minByOrNull { Duration.between(it.time, vehicle.expected).abs() }
        val match = closest(left.filter { it.line.routeId == vehicle.line.routeId && sameStart(it) })
            // Route ids can change between nightly timetables.
            ?: closest(left.filter { vehicle.line.number.isNotEmpty() && it.line.number == vehicle.line.number && it.line.agency == vehicle.line.agency && sameStart(it) })
        val hasLeft = vehicle.tripStart <= fresh!!.checkedAt
        if (!hasLeft && match != null) continue
        if (match != null) left.remove(match)
        if (match?.canBoard == false) continue
        if (vehicle.lastSeen != null && Duration.between(vehicle.lastSeen, now) > LIVE_MAX_AGE) continue
        val delay = match?.let { Math.floorDiv(Duration.between(it.time, vehicle.expected).seconds + 30, 60).toInt() }
        out += Arrival(
            line = match?.line ?: vehicle.line,
            time = vehicle.expected,
            status = when {
                !hasLeft -> ArrivalStatus.SCHEDULED
                vehicle.journey in offRoute -> ArrivalStatus.OFF_ROUTE
                (delay ?: 0) >= LATE_MINUTES || vehicle.journey in slipping -> ArrivalStatus.LATE
                else -> ArrivalStatus.ON_TIME
            },
            tripStart = vehicle.tripStart, delayMinutes = delay, platform = match?.platform.orEmpty(),
            vehicle = vehicle.takeIf { hasLeft }, shapeId = match?.shapeId, isLast = match?.isLast == true,
        )
    }
    left.filter { it.canBoard }.mapTo(out) { Arrival(it.line, it.time, ArrivalStatus.SCHEDULED, it.tripStart, platform = it.platform, shapeId = it.shapeId, isLast = it.isLast) }
    // A live one that is still listed, or was a moment ago, is about to come even when its minute has passed.
    return out.filter { it.time >= now.minus(if (it.isLive) DUE else Duration.ofSeconds(30)) }.sortedBy { it.time }
}

/** One list for each line and direction, by its next arrival. */
fun byLine(arrivals: List<Arrival>): List<List<Arrival>> =
    arrivals.groupBy { it.line.key to it.line.description }.values.sortedBy { it.first().time }

/** Notices predictions that keep moving away, as in a traffic jam. */
class SlipDetector {
    private val recent = HashMap<String, List<Instant>>()

    /** Returns the journeys whose arrival moved back by two minutes or more within the last few checks. */
    fun update(live: LiveSnapshot): Set<String> {
        val next = live.vehicles.associate { it.journey to (recent[it.journey].orEmpty() + it.expected).takeLast(5) }
        recent.clear()
        recent.putAll(next)
        return next.filterValues { Duration.between(it.min(), it.last()) >= Duration.ofMinutes(2) }.keys
    }
}

/** A single odd position is often a GPS error, so a vehicle must be far away twice in a row. */
class OffRouteDetector {
    private val far = HashMap<String, Int>()
    private val off = HashSet<String>()
    val journeys: Set<String> get() = off.toSet()

    @Synchronized fun update(journey: String, metersFromRoute: Double) {
        if (metersFromRoute > FAR_METERS) {
            far.merge(journey, 1, Int::plus)
            if (far.getValue(journey) >= 2) off += journey
        } else {
            far.remove(journey)
            if (metersFromRoute < BACK_METERS) off -= journey
        }
    }

    fun keepOnly(journeys: Set<String>) {
        far.keys.retainAll(journeys)
        off.retainAll(journeys)
    }

    private companion object {
        const val FAR_METERS = 150.0
        const val BACK_METERS = 80.0
    }
}
