package app.transitil.data

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(val lat: Double, val lon: Double) {
    fun metersTo(other: GeoPoint): Double {
        val dLat = Math.toRadians(other.lat - lat)
        val dLon = Math.toRadians(other.lon - lon)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat)) * cos(Math.toRadians(other.lat)) * sin(dLon / 2).pow(2)
        return 2 * 6_371_000 * asin(sqrt(a))
    }

    /** Distance to the nearest point of a line. Flat geometry is exact enough at the scale of a city. */
    fun metersToPath(path: List<GeoPoint>): Double {
        val kx = 111_320 * cos(Math.toRadians(lat))
        fun x(p: GeoPoint) = (p.lon - lon) * kx
        fun y(p: GeoPoint) = (p.lat - lat) * 110_574
        if (path.size == 1) return metersTo(path[0])
        return path.zipWithNext().minOf { (a, b) ->
            val dx = x(b) - x(a)
            val dy = y(b) - y(a)
            val length = dx * dx + dy * dy
            val t = if (length == 0.0) 0.0 else (-(x(a) * dx + y(a) * dy) / length).coerceIn(0.0, 1.0)
            hypot(x(a) + t * dx, y(a) + t * dy)
        }
    }
}

enum class Mode {
    BUS, RAIL, TRAM, CABLE;

    companion object {
        /** GTFS route types: 2 rail, 0 light rail, 5 cable car and funicular. The rest run on roads. */
        fun of(type: Int) = when (type) {
            2 -> RAIL
            0 -> TRAM
            5 -> CABLE
            else -> BUS
        }
    }
}

data class Stop(
    val id: Int,
    val code: Int?,
    val name: String,
    val city: String,
    val platform: String,
    val point: GeoPoint,
    val mode: Mode,
    /** The station that a platform belongs to. */
    val parent: Int? = null,
)

/** A line as one row of a list. [routeId] opens it in the direction shown. */
data class LineRef(
    val routeId: Int,
    val number: String,
    val mode: Mode,
    val agency: String,
    val description: String,
    /** The same for every direction, and unlike [routeId] it survives a new timetable. Empty when unknown. */
    val key: String = "",
)

data class LineStop(val stop: Stop, val minutesFromStart: Int)

data class LineDirection(
    val routeId: Int,
    /** Every route that runs this line in this direction, including variants. */
    val routeIds: Set<Int>,
    val headsign: String,
    val stops: List<LineStop>,
    /** Empty when the timetable has no path, as for Israel Railways. */
    val path: List<GeoPoint>,
)

/** The stop nearest to a vehicle on its way to stop number [board] of the line. Null when it is not near any of them. */
fun LineDirection.stopNear(vehicle: GeoPoint, board: Int): Int? =
    (0..board).minByOrNull { stops[it].stop.point.metersTo(vehicle) }?.takeIf { stops[it].stop.point.metersTo(vehicle) < 1_000 }

data class Line(val number: String, val mode: Mode, val agency: String, val directions: List<LineDirection>, val ref: LineRef? = null)

/** [noStreet] is true for a place with a name, like a library, while [area] says only its city. */
data class Place(val name: String, val area: String, val point: GeoPoint, val noStreet: Boolean = false)
