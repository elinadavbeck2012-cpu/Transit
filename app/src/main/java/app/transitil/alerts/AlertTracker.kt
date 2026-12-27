package app.transitil.alerts

import app.transitil.data.GeoPoint
import app.transitil.data.LineRef
import app.transitil.data.LiveSnapshot
import app.transitil.data.LiveVehicle
import app.transitil.data.LIVE_MAX_AGE
import app.transitil.data.Mode
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant

/** A stop in an alert. [code] is the number the live source knows, and [time] is from the timetable. */
data class AlertStop(val id: Int?, val name: String, val code: Int?, val time: Instant, val point: GeoPoint)

data class AlertRide(
    val line: LineRef, val tripStart: Instant, val board: AlertStop,
    /** Null when the user only asked to know when the line comes. */
    val alight: AlertStop? = null,
    /** The stop at which to say that it is time to get off. */
    val warnAt: AlertStop? = null,
)

/** [walk] is how long it takes to reach the first stop, when that is known. */
data class AlertPlan(val rides: List<AlertRide>, val walk: Duration? = null, val lead: Duration = Duration.ofMinutes(5)) {
    fun toJson(): String = JSONObject().put("walk", walk?.seconds ?: JSONObject.NULL).put("lead", lead.seconds).put(
        "rides", JSONArray(rides.map { r ->
            JSONObject().put("route", r.line.routeId).put("number", r.line.number).put("mode", r.line.mode.name).put("agency", r.line.agency)
                .put("to", r.line.description).put("start", r.tripStart.epochSecond).put("board", r.board.json())
                .put("alight", r.alight?.json() ?: JSONObject.NULL).put("warn", r.warnAt?.json() ?: JSONObject.NULL)
        }),
    ).toString()

    companion object {
        private fun AlertStop.json() = JSONObject().put("id", id ?: JSONObject.NULL).put("name", name).put("code", code ?: JSONObject.NULL).put("time", time.epochSecond)
            .put("lat", point.lat).put("lon", point.lon)
        private fun JSONObject.stop() = AlertStop(
            if (isNull("id")) null else getInt("id"), getString("name"), if (isNull("code")) null else getInt("code"), Instant.ofEpochSecond(getLong("time")), GeoPoint(getDouble("lat"), getDouble("lon")),
        )

        fun parse(json: String): AlertPlan = JSONObject(json).let { o ->
            val rides = o.getJSONArray("rides")
            AlertPlan(
                (0 until rides.length()).map { rides.getJSONObject(it) }.map { r ->
                    AlertRide(
                        LineRef(r.getInt("route"), r.getString("number"), Mode.valueOf(r.getString("mode")), r.getString("agency"), r.getString("to")),
                        Instant.ofEpochSecond(r.getLong("start")), r.getJSONObject("board").stop(),
                        r.optJSONObject("alight")?.stop(), r.optJSONObject("warn")?.stop(),
                    )
                },
                if (o.isNull("walk")) null else Duration.ofSeconds(o.getLong("walk")), Duration.ofSeconds(o.getLong("lead")),
            )
        }
    }
}

/** Where a time comes from. A time that was live but is no longer confirmed is an estimate, and is called one. */
enum class TimeSource { LIVE, ESTIMATE, TIMETABLE }

data class Estimate(val time: Instant, val source: TimeSource)

sealed interface AlertEvent {
    val ride: AlertRide
    data class Leave(override val ride: AlertRide, val arrival: Estimate) : AlertEvent
    data class Coming(override val ride: AlertRide, val arrival: Estimate) : AlertEvent
    data class GetOff(override val ride: AlertRide, val arrival: Estimate) : AlertEvent
    /** The next vehicle seems to have gone before the user could reach it. */
    data class Missed(override val ride: AlertRide, val arrival: Estimate) : AlertEvent
}

/** What is being waited for. [riding] is false until the vehicle should have left the user's stop. */
data class AlertProgress(val ride: AlertRide, val riding: Boolean, val next: Estimate)

/**
 * Decides when to alert. It holds no clock, network or location of its own, so that every case can be tested.
 * It cannot know whether the user really got on, and assumes so once the vehicle has called at the stop.
 */
class AlertTracker(val plan: AlertPlan, saved: String? = null) {
    private var index = 0
    private var riding = false
    private var left = false
    private var announced = false
    private var warned = false
    /** How late the vehicle was when it was last seen. */
    private var delay: Duration? = null
    /** When the user got off to change to this ride. Null for the first ride. */
    private var changedAt: Instant? = null

    init {
        if (saved != null) JSONObject(saved).let { o ->
            index = o.getInt("index")
            riding = o.getBoolean("riding")
            left = o.getBoolean("left")
            announced = o.getBoolean("announced")
            warned = o.getBoolean("warned")
            if (o.has("delay")) delay = Duration.ofSeconds(o.getLong("delay"))
            if (o.has("changed")) changedAt = Instant.ofEpochSecond(o.getLong("changed"))
        }
    }

    /** Enough to go on after Android closed the app, without repeating an alert. */
    fun save(): String = JSONObject().put("index", index).put("riding", riding).put("left", left).put("announced", announced)
        .put("warned", warned).put("delay", delay?.seconds).put("changed", changedAt?.epochSecond).toString()

    val ride get() = plan.rides.getOrNull(index)
    val finished get() = ride == null

    /** The stop whose live arrivals matter now. */
    val watchedStop: AlertStop? get() = ride?.let { if (riding) it.alight else it.board }
    /** The location helps only on board, to notice the stop before the last. */
    fun wantsLocation(now: Instant): Boolean {
        val warn = ride?.warnAt?.takeIf { riding && !warned } ?: return false
        return now >= warn.time.plus(delay ?: Duration.ZERO).minus(LOOK_AROUND)
    }

    fun progress(): AlertProgress? = ride?.let { AlertProgress(it, riding, estimate(watchedStop ?: it.board, null)) }

    private var lastLive: Pair<AlertStop, Estimate>? = null

    private fun estimate(stop: AlertStop, live: Instant?): Estimate = when {
        live != null -> Estimate(live, TimeSource.LIVE)
        lastLive?.first == stop -> lastLive!!.second
        delay != null -> Estimate(stop.time.plus(delay), TimeSource.ESTIMATE)
        else -> Estimate(stop.time, TimeSource.TIMETABLE)
    }

    /** [snapshot] is the last answer about [watchedStop], and [me] the location if it is known. */
    fun update(now: Instant, snapshot: LiveSnapshot?, me: GeoPoint?): List<AlertEvent> {
        val events = mutableListOf<AlertEvent>()
        val ride = ride ?: return events
        val stop = watchedStop ?: return events
        val fresh = snapshot?.takeIf { Duration.between(it.checkedAt, now) <= LIVE_MAX_AGE }
        val live = fresh?.vehicles?.filter { it.isTripOf(ride) && it.tripStart <= fresh.checkedAt }
            ?.minByOrNull { Duration.between(stop.time, it.expected).abs() }?.expected
        if (live != null) delay = Duration.between(stop.time, live)
        lastLive = live?.let { stop to Estimate(it, TimeSource.LIVE) }
        val arrival = estimate(stop, live)
        if (!riding) {
            val passed = now >= arrival.time.plus(BOARDING)
            val changed = changedAt
            if (passed && changed != null && arrival.time.plus(BOARDING) <= changed) {
                // It may be late as well, so give the live source a chance to say so.
                if (now < changed.plus(LIVE_MAX_AGE)) return events
                index = plan.rides.size
                return listOf(AlertEvent.Missed(ride, arrival))
            }
            if (!passed && !left && index == 0 && plan.walk != null && now >= arrival.time.minus(plan.walk).minus(MARGIN)) {
                left = true
                events += AlertEvent.Leave(ride, arrival)
            }
            if (!passed && !announced && now >= arrival.time.minus(plan.lead)) {
                announced = true
                events += AlertEvent.Coming(ride, arrival)
            }
            if (passed) {
                riding = true
                lastLive = null
                if (ride.alight == null) next(now)
            }
        } else {
            val warn = ride.warnAt ?: ride.board
            val warnTime = arrival.time.minus(Duration.between(warn.time, stop.time))
            // Being near the stop counts only when the time is right too, because a route can pass the same place twice.
            val near = me != null && ride.warnAt != null && now >= warnTime.minus(LOOK_AROUND) &&
                (me.metersTo(ride.warnAt.point) < NEAR_METERS || me.metersTo(stop.point) < NEAR_METERS)
            if (!warned && (now >= warnTime || near)) {
                warned = true
                events += AlertEvent.GetOff(ride, arrival)
            }
            if (warned && now >= arrival.time.plus(BOARDING)) next(now)
        }
        return events
    }

    private fun next(now: Instant) {
        index++
        changedAt = now
        riding = false
        announced = false
        warned = false
        delay = null
        lastLive = null
    }

    private fun LiveVehicle.isTripOf(ride: AlertRide) = Duration.between(tripStart, ride.tripStart).abs() < Duration.ofMinutes(1) &&
        (line.routeId == ride.line.routeId || line.number.isNotEmpty() && line.number == ride.line.number && line.agency == ride.line.agency)

    private companion object {
        val BOARDING: Duration = Duration.ofSeconds(60)
        /** A little time to put on shoes. */
        val MARGIN: Duration = Duration.ofMinutes(1)
        /** How long before the expected time the location is used. */
        val LOOK_AROUND: Duration = Duration.ofMinutes(10)
        const val NEAR_METERS = 200.0
    }
}
