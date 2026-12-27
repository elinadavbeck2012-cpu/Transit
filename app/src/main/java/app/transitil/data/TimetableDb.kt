package app.transitil.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos

val IsraelZone: ZoneId = ZoneId.of("Asia/Jerusalem")

data class TimetableInfo(val builtAt: String, val validFrom: LocalDate, val validTo: LocalDate) {
    fun isExpired(today: LocalDate) = today > validTo
}

/** Read-only queries over the timetable file built by etl/build_db.py. All calls block. */
class TimetableDb private constructor(private val db: SQLiteDatabase) {

    val path: String = db.path

    val info: TimetableInfo

    init {
        val meta = db.list("select key, value from meta") { it.getString(0) to it.getString(1) }.toMap()
        require(meta["schema"] == SCHEMA.toString()) { "unsupported timetable format ${meta["schema"]}" }
        info = TimetableInfo(
            builtAt = meta.getValue("built_at"),
            validFrom = LocalDate.parse(meta.getValue("valid_from"), DateTimeFormatter.BASIC_ISO_DATE),
            validTo = LocalDate.parse(meta.getValue("valid_to"), DateTimeFormatter.BASIC_ISO_DATE),
        )
    }

    /** Stops as GeoJSON for the map. Platforms are represented by their station. */
    fun stopsGeoJson(): String = buildString {
        append("""{"type":"FeatureCollection","features":[""")
        var first = true
        db.rawQuery("select id, name, lat, lon, kind from stop where kind >= 0 and parent is null", null).use { c ->
            while (c.moveToNext()) {
                if (!first) append(',')
                first = false
                append("""{"type":"Feature","properties":{"id":""").append(c.getInt(0))
                append(""","kind":""").append(c.getInt(4))
                append(""","name":""").append(org.json.JSONObject.quote(c.getString(1)))
                append("""},"geometry":{"type":"Point","coordinates":[""")
                append(c.getInt(3) / 1e6).append(',').append(c.getInt(2) / 1e6).append("]}}")
            }
        }
        append("]}")
    }

    fun stop(id: Int): Stop? = db.list("$STOP where id = ?", id) { it.stop() }.firstOrNull()

    fun nearby(point: GeoPoint, limit: Int, radiusMeters: Int = 1500): List<Stop> {
        val dLat = radiusMeters / 110_574.0
        val dLon = radiusMeters / (111_320 * cos(Math.toRadians(point.lat)))
        return db.list(
            "$STOP where kind >= 0 and parent is null and lat between ? and ? and lon between ? and ?",
            micro(point.lat - dLat), micro(point.lat + dLat), micro(point.lon - dLon), micro(point.lon + dLon),
        ) { it.stop() }
            .map { it to it.point.metersTo(point) }
            .filter { it.second <= radiusMeters }
            .sortedBy { it.second }
            .take(limit)
            .map { it.first }
    }

    fun searchStops(query: String, near: GeoPoint?, limit: Int): List<Stop> {
        val tokens = SearchText.tokens(query)
        if (tokens.isEmpty()) return emptyList()
        val byCode = tokens.singleOrNull()?.toIntOrNull()
            ?.let { code -> db.list("$STOP where code = ? and kind >= 0", code) { it.stop() } }.orEmpty()
        val where = tokens.joinToString(" and ") { "norm like ?" }
        val byName = db.list(
            "$STOP where kind >= 0 and parent is null and $where",
            *tokens.map { "%$it%" }.toTypedArray(),
        ) { it.stop() }
        val joined = tokens.joinToString(" ")
        val ranked = byName.sortedWith(
            compareBy<Stop> { stop ->
                val name = SearchText.normalize(stop.name)
                val words = name.split(' ') + SearchText.tokens(stop.city)
                when {
                    !tokens.all { t -> words.any { it.startsWith(t) } } -> 3
                    // With a known position the nearest match is more useful than the closest spelling.
                    near != null || name == joined -> 0
                    name.startsWith(joined) -> 1
                    else -> 2
                }
            }.thenBy { near?.metersTo(it.point) ?: 0.0 }.thenBy { it.name },
        )
        return (byCode + ranked).distinctBy { it.id }.take(limit)
    }

    /** Lines whose number matches, nearest first. One row per licensed line. */
    fun searchLines(query: String, near: GeoPoint?, limit: Int): List<LineRef> {
        val number = SearchText.normalize(query).removePrefix("קו ").replace(" ", "")
        if (number.isEmpty() || number.length > 5 || !number[0].isDigit()) return emptyList()
        data class Row(val ref: LineRef, val line: Int, val exact: Boolean)
        val rows = db.list(
            "$ROUTE where r.num = ? or r.num glob ? order by r.id", number, "$number[^0-9]*",
        ) { Row(it.lineRef(), it.getInt(7), it.getString(1) == number) }
            .groupBy { it.line to it.ref.agency }.map { it.value.first() }
        if (rows.isEmpty()) return emptyList()
        val distance: Map<Int, Double> = if (near == null) emptyMap() else rows.associate { row ->
            row.ref.routeId to Double.MAX_VALUE
        } + nearestStopMeters(rows.map { it.ref.routeId }, near)
        return rows.sortedWith(
            compareByDescending<Row> { it.exact }.thenBy { distance[it.ref.routeId] ?: 0.0 },
        ).take(limit).map { it.ref }
    }

    private val stopPoints: Map<Int, GeoPoint> by lazy {
        db.list("select id, lat, lon from stop where kind >= 0") { it.getInt(0) to GeoPoint(it.getInt(1) / 1e6, it.getInt(2) / 1e6) }.toMap()
    }

    private fun nearestStopMeters(routeIds: List<Int>, near: GeoPoint): Map<Int, Double> = db.list(
        "select route, stops, min(id) from pattern where route in (${routeIds.joinToString(",")}) group by route",
    ) { it.getInt(0) to decodePatternStops(it.getBlob(1)) }.associate { (route, stops) ->
        route to (stops.minOfOrNull { stopPoints[it.stopId]?.metersTo(near) ?: Double.MAX_VALUE } ?: Double.MAX_VALUE)
    }

    /** Lines that can be boarded at a stop, including every platform of a station. */
    fun linesAt(stopId: Int): List<LineRef> {
        val ids = listOf(stopId) + db.list("select id from stop where parent = ?", stopId) { it.getInt(0) }
        val marks = ids.joinToString(",")
        return db.list(
            "select r.id, r.num, r.origin, r.dest, r.type, a.name, p.headsign, r.line, sp.stop, p.stops " +
                "from stop_pattern sp join pattern p on p.id = sp.pattern join route r on r.id = p.route " +
                "join agency a on a.id = r.agency where sp.stop in ($marks)",
        ) { c ->
            val stop = c.getInt(8)
            if (decodePatternStops(c.getBlob(9)).none { it.stopId == stop && it.canBoard }) null
            else c.lineRef().copy(description = headsignText(c.getString(6), c.getString(3), Mode.of(c.getInt(4))))
        }.filterNotNull()
            .distinctBy { Triple(it.number, it.agency, it.description) }
            .sortedWith(compareBy({ it.mode != Mode.RAIL }, { leadingNumber(it.number) }, { it.number }, { it.description }))
    }

    /** Every direction of the line that [routeId] belongs to; the busiest pattern stands for each. */
    fun line(routeId: Int): Line? {
        val ref = db.list("$ROUTE where r.id = ?", routeId) { it.lineRef() to (if (it.isNull(7)) null else it.getInt(7)) }
            .firstOrNull() ?: return null
        val (line, licence) = ref
        data class Candidate(val id: Int, val route: Int, val shape: Int?, val headsign: String, val dir: String, val trips: Int, val stops: ByteArray, val dest: String)
        // Rail routes have no line number, so only the chosen route is shown.
        val same = if (line.mode == Mode.RAIL || licence == null) "r.id = $routeId"
        else "r.line = $licence and r.agency = (select agency from route where id = $routeId)"
        val all = db.list(
            "select p.id, p.route, p.shape, p.headsign, r.dir, (select count(*) from trip t where t.pattern = p.id), p.stops, r.dest " +
                "from pattern p join route r on r.id = p.route where $same",
        ) { Candidate(it.getInt(0), it.getInt(1), if (it.isNull(2)) null else it.getInt(2), it.getString(3), it.getString(4), it.getInt(5), it.getBlob(6), it.getString(7)) }
        val chosen = all.groupBy { it.dir }.values.map { group ->
            // The opened route wins in its own direction, so the user sees what they tapped.
            (group.filter { it.route == routeId }.ifEmpty { group }).maxBy { it.trips }
        }.sortedBy { it.route != routeId }
        val directions = chosen.map { c ->
            val pattern = decodePatternStops(c.stops)
            val byId = pattern.map { it.stopId }.distinct().chunked(500).flatMap { ids ->
                db.list("$STOP where id in (${ids.joinToString(",")})") { it.stop() }
            }.associateBy { it.id }
            LineDirection(
                routeId = c.route,
                headsign = headsignText(c.headsign, c.dest, line.mode),
                stops = pattern.mapNotNull { p -> byId[p.stopId]?.let { LineStop(it, p.offset / 60) } },
                path = c.shape?.let { id -> db.list("select points from shape where id = ?", id) { decodeShape(it.getBlob(0)) }.firstOrNull() }.orEmpty(),
            )
        }
        return if (directions.isEmpty()) null else Line(line.number, line.mode, line.agency, directions)
    }

    fun close() = db.close()

    private fun Cursor.stop() = Stop(
        id = getInt(0),
        code = if (isNull(1)) null else getInt(1),
        name = getString(2),
        city = getString(3),
        platform = getString(4),
        point = GeoPoint(getInt(5) / 1e6, getInt(6) / 1e6),
        mode = Mode.of(getInt(7)),
    )

    private fun Cursor.lineRef() = LineRef(
        routeId = getInt(0),
        number = getString(1),
        mode = Mode.of(getInt(4)),
        agency = getString(5),
        description = describeEnds(getString(2), getString(3)),
    )

    companion object {
        const val SCHEMA = 1
        private const val STOP = "select id, code, name, city, platform, lat, lon, kind from stop"
        private const val ROUTE =
            "select r.id, r.num, r.origin, r.dest, r.type, a.name, null, r.line from route r join agency a on a.id = r.agency"

        /** Throws when the file is damaged or has an unknown format. */
        fun open(file: File): TimetableDb {
            val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
            return try {
                TimetableDb(db)
            } catch (e: Exception) {
                db.close()
                throw e
            }
        }

        private fun micro(degrees: Double) = Math.round(degrees * 1e6).toInt()
        private fun leadingNumber(text: String) = text.takeWhile { it.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE

        /** Headsigns look like "city_stop". For trains the field holds the train number, so the last station is used. */
        private fun headsignText(text: String, dest: String, mode: Mode) =
            if (mode == Mode.RAIL || text.isBlank()) dest.substringBeforeLast('-').trim() else text.replace("_", ", ")

        private fun <T> SQLiteDatabase.list(sql: String, vararg args: Any, map: (Cursor) -> T): List<T> {
            // Numbers are inlined: rawQuery binds everything as text, which never equals an integer expression.
            val parts = sql.split('?')
            val text = mutableListOf<String>()
            val full = buildString {
                parts.forEachIndexed { i, part ->
                    append(part)
                    if (i < args.size) when (val arg = args[i]) {
                        is Int -> append(arg)
                        else -> { append('?'); text += arg.toString() }
                    }
                }
            }
            return rawQuery(full, text.toTypedArray()).use { c ->
                ArrayList<T>(c.count).apply { while (c.moveToNext()) add(map(c)) }
            }
        }
    }
}
