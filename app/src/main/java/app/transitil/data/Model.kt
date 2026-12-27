package app.transitil.data

import kotlin.math.asin
import kotlin.math.cos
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
)

/** A line as one row of a list. [routeId] opens it in the direction shown. */
data class LineRef(
    val routeId: Int,
    val number: String,
    val mode: Mode,
    val agency: String,
    val description: String,
)

data class LineStop(val stop: Stop, val minutesFromStart: Int)

data class LineDirection(
    val routeId: Int,
    val headsign: String,
    val stops: List<LineStop>,
    /** Empty when the timetable has no path, as for Israel Railways. */
    val path: List<GeoPoint>,
)

data class Line(val number: String, val mode: Mode, val agency: String, val directions: List<LineDirection>)

data class Place(val name: String, val area: String, val point: GeoPoint)
