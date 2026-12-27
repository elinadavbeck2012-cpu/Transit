package app.transitil.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Duration
import java.time.Instant

enum class LiveState { CHECKING, OK, UNAVAILABLE }

data class StopArrivals(
    val stopId: Int,
    val arrivals: List<Arrival>,
    val live: LiveState,
    /** When the live source last answered. */
    val checkedAt: Instant?,
    val now: Instant,
)

/** Follows a stop for as long as someone is looking. */
class ArrivalsWatcher(private val source: RealtimeSource, private val clock: () -> Instant = Instant::now) {

    /** [refresh] asks for an immediate check. [watchRoutes] also looks for vehicles that left their route. */
    fun watch(db: TimetableDb, stop: Stop, refresh: Flow<Unit>, watchRoutes: Boolean): Flow<StopArrivals> = flow {
        val slips = SlipDetector()
        val offRoute = OffRouteDetector()
        var slipping = emptySet<String>()
        var snapshot: LiveSnapshot? = null
        var state = LiveState.CHECKING
        var scheduled = emptyList<Departure>()
        var scheduledAt = Instant.MIN
        var nextCheck = clock()
        suspend fun show() {
            val now = clock()
            if (scheduledAt < now.minusSeconds(60)) {
                scheduled = db.upcoming(stop.id, now)
                scheduledAt = now
            }
            emit(StopArrivals(stop.id, mergeArrivals(scheduled, snapshot, now, slipping, offRoute.journeys), state, snapshot?.checkedAt, now))
        }
        show()
        while (true) {
            if (clock() >= nextCheck) {
                try {
                    val fresh = source.arrivals(stop.code ?: throw IOException("no stop number"))
                    snapshot = fresh
                    slipping = slips.update(fresh)
                    offRoute.keepOnly(fresh.vehicles.mapTo(HashSet()) { it.journey })
                    state = LiveState.OK
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    state = LiveState.UNAVAILABLE
                }
                nextCheck = clock().plus(CHECK_EVERY)
                show()
                if (watchRoutes && state == LiveState.OK) {
                    val next = mergeArrivals(scheduled, snapshot, clock()).filter { it.isLive && it.line.mode != Mode.RAIL }.take(3)
                    checkRoutes(db, next, stop.code!!, offRoute)
                    show()
                }
            }
            if (withTimeoutOrNull(TICK_MS) { refresh.first() } != null) nextCheck = clock()
            else show()
        }
    }

    private suspend fun checkRoutes(db: TimetableDb, arrivals: List<Arrival>, stopCode: Int, detector: OffRouteDetector) = coroutineScope {
        arrivals.map { arrival ->
            async {
                val path = arrival.shapeId?.let(db::path)?.takeIf { it.size > 1 } ?: return@async null
                val at = try {
                    source.position(arrival.vehicle!!, stopCode)
                } catch (e: IOException) {
                    null
                } ?: return@async null
                arrival.vehicle!!.journey to at.metersToPath(path)
            }
        }.awaitAll().filterNotNull().forEach { (journey, meters) -> detector.update(journey, meters) }
    }

    private companion object {
        val CHECK_EVERY: Duration = Duration.ofSeconds(30)
        const val TICK_MS = 10_000L
    }
}
