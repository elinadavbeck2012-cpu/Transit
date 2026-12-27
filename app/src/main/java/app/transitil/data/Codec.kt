package app.transitil.data

/** Reads the zigzag varints written by etl/build_db.py. */
class VarintReader(private val bytes: ByteArray) {
    private var pos = 0
    val hasNext get() = pos < bytes.size

    fun next(): Int {
        var result = 0
        var shift = 0
        while (true) {
            val b = bytes[pos++].toInt()
            result = result or ((b and 127) shl shift)
            if (b and 128 == 0) break
            shift += 7
        }
        return (result ushr 1) xor -(result and 1)
    }
}

/** A stop along a pattern. [offset] is seconds after the trip starts. */
data class PatternStop(val stopId: Int, val offset: Int, val canBoard: Boolean, val canAlight: Boolean)

fun decodePatternStops(blob: ByteArray): List<PatternStop> {
    val reader = VarintReader(blob)
    val out = ArrayList<PatternStop>()
    var id = 0
    var time = 0
    while (reader.hasNext) {
        id += reader.next()
        val packed = reader.next()
        // Arithmetic shift, so that negative steps keep their value.
        time += packed shr 2
        out += PatternStop(id, time, canBoard = packed and 1 == 0, canAlight = packed and 2 == 0)
    }
    return out
}

fun decodeShape(blob: ByteArray): List<GeoPoint> {
    val reader = VarintReader(blob)
    val out = ArrayList<GeoPoint>()
    var x = 0
    var y = 0
    while (reader.hasNext) {
        x += reader.next()
        y += reader.next()
        out += GeoPoint(y / 1e5, x / 1e5)
    }
    return out
}
