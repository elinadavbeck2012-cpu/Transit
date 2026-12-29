package app.transitil.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** When a bus gets to a stop of its line. Not [checked]: worked out from the stops around it, so it is only an estimate. */
data class StopTime(val time: Instant, val checked: Boolean, val status: ArrivalStatus)

sealed interface LineLive {
    /** Not asked for, as for trains. */
    data object Off : LineLive
    data object Checking : LineLive
    data object NeedsLocation : LineLive
    data object NoBus : LineLive
    data object Unavailable : LineLive
    /** One bus and its [times], by the place of the stop on the line. Stops it has passed are not there. */
    data class Bus(
        val vehicle: LiveVehicle, val times: Map<Int, StopTime>, val checkedAt: Instant, val now: Instant,
        val position: GeoPoint? = null,
        /** Whether it is known to be the nearest to the user, and not only the next to come. */
        val nearest: Boolean = true,
    ) : LineLive
}

/** A stop that a bus near [me] has not reached yet. A line can pass the same place twice, and then the later time counts. */
internal fun LineDirection.stopAhead(me: GeoPoint): Int {
    val meters = stops.map { it.stop.point.metersTo(me) }
    return minOf(meters.indexOfLast { it <= meters.min() + 150 } + 2, stops.lastIndex)
}

/** The stops worth asking about: each of the next ones, and fewer further on. The source looks only half an hour ahead. */
internal fun LineDirection.stopsToAsk(next: Int): List<Int> =
    listOf(-1, 0, 1, 3, 6, 12).map { next + it }.filter { it in stops.indices && stops[it].minutesFromStart - stops[next].minutesFromStart <= 25 }

private fun LineDirection.planned(bus: LiveVehicle, stop: Int): Instant = bus.tripStart.plusSeconds(60L * stops[stop].minutesFromStart)

/** The first stop still ahead when the bus stays [delay] behind the timetable. */
internal fun LineDirection.nextStop(bus: LiveVehicle, delay: Duration, now: Instant): Int =
    stops.indices.firstOrNull { planned(bus, it).plus(delay) >= now } ?: stops.lastIndex

/** [answers] holds what each stop that was asked said about this bus: when it comes, or null when it is not on its way there. */
internal fun LineDirection.timesOf(bus: LiveVehicle, answers: Map<Int, Instant?>, now: Instant): Map<Int, StopTime> {
    val delays = answers.mapNotNull { (stop, time) -> time?.let { stop to Duration.between(planned(bus, stop), it).seconds } }.toMap().toSortedMap()
    if (delays.isEmpty()) return emptyMap()
    val passed = answers.filter { (stop, time) -> time == null && stop < delays.firstKey() }.keys.maxOrNull() ?: -1
    fun status(delay: Long) = if (delay >= 60 * LATE_MINUTES) ArrivalStatus.LATE else ArrivalStatus.ON_TIME
    return stops.indices.drop(passed + 1).mapNotNull { stop ->
        delays[stop]?.let { return@mapNotNull stop to StopTime(answers.getValue(stop)!!, true, status(it)) }
        // Other variants of the line may skip stops, so nothing is guessed for them.
        if (bus.line.routeId != routeId) return@mapNotNull null
        val before = delays.headMap(stop).let { if (it.isEmpty()) null else it.lastKey() }
        val after = delays.tailMap(stop).let { if (it.isEmpty()) null else it.firstKey() }
        val delay = when {
            before == null -> delays.getValue(after!!)
            after == null -> delays.getValue(before)
            else -> delays.getValue(before) + (delays.getValue(after) - delays.getValue(before)) * (stop - before) / (after - before)
        }
        val time = planned(bus, stop).plusSeconds(delay)
        if (before == null && time < now) null else stop to StopTime(time, false, status(delay))
    }.toMap()
}

/** Follows one bus along its line for as long as someone is looking. */
class LineWatcher(private val source: RealtimeSource, private val clock: () -> Instant = Instant::now) {

    /** The next bus to stop number [board], or the one nearest to the user when that is null. */
    fun follow(direction: LineDirection, board: Int?, me: StateFlow<GeoPoint?>, refresh: Flow<Unit>): Flow<LineLive> = flow {
        emit(LineLive.Checking)
        var last: LineLive.Bus? = null
        var nextCheck = clock()
        while (true) {
            if (clock() >= nextCheck) {
                val here = me.value
                if (board == null && here == null) {
                    emit(LineLive.NeedsLocation)
                    me.filterNotNull().first()
                    emit(LineLive.Checking)
                    continue
                }
                val found = try {
                    find(direction, board, here, last)
                } catch (e: IOException) {
                    LineLive.Unavailable
                }
                if (found is LineLive.Bus) last = found
                else if (found is LineLive.NoBus) last = null
                if (last == null) emit(found)
                nextCheck = clock().plus(CHECK_EVERY)
            }
            last?.let {
                val now = clock()
                if (Duration.between(it.checkedAt, now) <= LIVE_MAX_AGE) emit(it.copy(now = now))
                else {
                    last = null
                    emit(LineLive.Unavailable)
                }
            }
            if (withTimeoutOrNull(TICK_MS) { refresh.first() } != null) nextCheck = clock()
        }
    }

    private suspend fun find(direction: LineDirection, board: Int?, me: GeoPoint?, last: LineLive.Bus?): LineLive = coroutineScope {
        fun code(stop: Int) = direction.stops[stop].stop.code ?: throw IOException("no stop number")
        val anchor = board ?: direction.stopAhead(me!!)
        val answer = source.arrivals(code(anchor))
        val coming = answer.vehicles.filter { it.line.routeId in direction.routeIds && it.tripStart <= answer.checkedAt }.sortedBy { it.expected }
        if (coming.isEmpty()) return@coroutineScope LineLive.NoBus
        val places = if (board != null) emptyMap() else coming.take(3).map { bus ->
            async {
                try {
                    source.position(bus, code(anchor))?.let { bus.journey to it }
                } catch (e: IOException) {
                    null
                }
            }
        }.awaitAll().filterNotNull().toMap()
        val bus = coming.filter { it.journey in places }.minByOrNull { places.getValue(it.journey).metersTo(me!!) } ?: coming.first()
        val now = clock()
        val next = last?.takeIf { it.vehicle.journey == bus.journey }?.times?.entries?.filter { it.value.time >= now }?.minOfOrNull { it.key }
            ?: direction.nextStop(bus, Duration.between(direction.planned(bus, anchor), bus.expected), now)
        val answers = direction.stopsToAsk(minOf(next, anchor)).filter { it != anchor }.map { stop ->
            async {
                try {
                    val time = source.arrivals(code(stop)).vehicles.firstOrNull { it.journey == bus.journey }?.expected
                    // On a loop the same stop comes twice, and the answer may be about the other time.
                    val other = time != null && Duration.between(direction.planned(bus, stop), time)
                        .minus(Duration.between(direction.planned(bus, anchor), bus.expected)).abs() > Duration.ofMinutes(20)
                    if (other) null else stop to time
                } catch (e: IOException) {
                    null
                }
            }
        }.awaitAll().filterNotNull().toMap() + (anchor to bus.expected)
        val times = direction.timesOf(bus, answers, now)
        // The source drops the bus from a stop when its minute begins, so it stays there as coming now for that minute.
        val due = last?.takeIf { it.vehicle.journey == bus.journey }?.times.orEmpty()
            .filter { (stop, at) -> stop < (times.keys.minOrNull() ?: 0) && at.checked && at.time <= now && Duration.between(at.time, now) < Duration.ofMinutes(1) }
        LineLive.Bus(bus, due + times, answer.checkedAt, now, places[bus.journey], bus.journey in places)
    }

    private companion object {
        val CHECK_EVERY: Duration = Duration.ofSeconds(30)
        const val TICK_MS = 10_000L
    }
}
