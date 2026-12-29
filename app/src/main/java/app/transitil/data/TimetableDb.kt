package app.transitil.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos

val IsraelZone: ZoneId = ZoneId.of("Asia/Jerusalem")

/** GTFS counts seconds from twelve hours before noon, which differs from midnight on the days the clock changes. */
fun serviceDayStart(date: LocalDate): Instant = date.atTime(12, 0).atZone(IsraelZone).toInstant().minusSeconds(12 * 3600)

/** Night lines run until about four in the morning, and belong to the evening before. */
/** The kind of a railway station in the stop table. */
private const val RAIL = 2

internal fun nextMorning(time: Instant): Instant {
    val local = time.atZone(IsraelZone)
    val four = local.toLocalDate().atTime(4, 0).atZone(IsraelZone)
    return (if (local < four) four else local.toLocalDate().plusDays(1).atTime(4, 0).atZone(IsraelZone)).toInstant()
}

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

    fun stop(id: Int): Stop? = db.list("$STOP where id = ?", id) { it.stop() }.firstOrNull()

    /** The stop, or its station when it is a platform. */
    fun station(id: Int): Stop? = stop(id)?.let { s -> s.parent?.let(::stop) ?: s }

    /** Railway stations. Everything else that lists or finds stops leaves them out, because trains have screens of their own. */
    fun trainStations(): List<Stop> = db.list("$STOP where kind = $RAIL and parent is null order by name") { it.stop() }

    fun nearby(point: GeoPoint, limit: Int, radiusMeters: Int = 1500): List<Stop> {
        val dLat = radiusMeters / 110_574.0
        val dLon = radiusMeters / (111_320 * cos(Math.toRadians(point.lat)))
        return db.list(
            "$STOP where kind >= 0 and kind != $RAIL and parent is null and lat between ? and ? and lon between ? and ?",
            micro(point.lat - dLat), micro(point.lat + dLat), micro(point.lon - dLon), micro(point.lon + dLon),
        ) { it.stop() }
            .map { it to it.point.metersTo(point) }
            .filter { it.second <= radiusMeters }
            .sortedBy { it.second }
            .take(limit)
            .map { it.first }
    }

    private class Named(val stop: Stop, val name: String, val all: String)

    /** The names of all stops, kept in memory so that every letter gets its answer at once. */
    private val named: List<Named> by lazy {
        db.list("$STOP where kind >= 0 and kind != $RAIL and parent is null") { c ->
            val stop = c.stop()
            val name = SearchText.normalize(stop.name)
            Named(stop, name, " $name ${SearchText.normalize(stop.city)} ")
        }
    }

    /** Reads the names before the first letter is typed. */
    fun warmUp() { named.size }

    fun searchStops(query: String, near: GeoPoint?, limit: Int): List<Stop> {
        val tokens = SearchText.tokens(query)
        if (tokens.isEmpty()) return emptyList()
        val byCode = tokens.singleOrNull()?.toIntOrNull()
            ?.let { code -> db.list("$STOP where code = ? and kind >= 0 and kind != $RAIL", code) { it.stop() } }.orEmpty()
        val joined = tokens.joinToString(" ")
        // Each stop is weighed once. The first letters fit thousands of them, and weighing inside the comparison took seconds.
        class Match(val stop: Stop, val fit: Int, val meters: Double)
        val ranked = named.asSequence().filter { n -> tokens.all { it in n.all } }.map { n ->
            val fit = when {
                !tokens.all { " $it" in n.all } -> 3
                // With a known position the nearest match is more useful than the closest spelling.
                near != null || n.name == joined -> 0
                n.name.startsWith(joined) -> 1
                else -> 2
            }
            // "הרצל" is more likely the street than the beginning of "הרצליה".
            Match(n.stop, if (tokens.all { " $it " in n.all }) fit else fit + 4, near?.metersTo(n.stop.point) ?: 0.0)
        }.sortedWith(compareBy<Match> { it.fit }.thenBy { it.meters }.thenBy { it.stop.name }).map { it.stop }
        return (byCode.asSequence() + ranked).distinctBy { it.id }.take(limit).toList()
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
        val marks = withPlatforms(stopId).joinToString(",")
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

    /** The line with this [LineRef.key], or null when it is not in this timetable. */
    fun lineByKey(key: String): LineRef? {
        val (licence, a, b) = key.split("|", limit = 3).takeIf { it.size == 3 } ?: return null
        val found = if (licence.isEmpty()) db.list("$ROUTE where r.origin = ? and r.dest = ? order by r.id limit 1", a, b) { it.lineRef() }
        else db.list("$ROUTE where r.line = ? and r.num = ? and a.name = ? order by r.id limit 1", licence.toIntOrNull() ?: return null, a, b) { it.lineRef() }
        return found.firstOrNull()
    }

    /** A saved stop. The number on its sign finds it if the Ministry gave it a new id. */
    fun savedStop(id: Int, code: Int?): Stop? = stop(id)?.takeIf { code == null || it.code == code }
        ?: code?.let { db.list("$STOP where code = ? and kind >= 0 order by parent is not null, id limit 1", it) { c -> c.stop() }.firstOrNull() }

    fun platforms(stationId: Int): Set<Int> = db.list("select id from stop where parent = ?", stationId) { it.getInt(0) }.toSet()
    private fun withPlatforms(stopId: Int) = platforms(stopId) + stopId

    /** A pattern calling at a stop, [offset] seconds after its first stop. */
    private class Call(val line: LineRef, val shape: Int?, val offset: Int, val platform: String, val canBoard: Boolean)

    private fun callsAt(stopId: Int, routes: Set<Int>?): Map<Int, List<Call>> {
        val filter = if (routes == null) "" else " and p.route in (${routes.joinToString(",")})"
        return db.list(
            "select r.id, r.num, r.origin, r.dest, r.type, a.name, p.headsign, r.line, sp.stop, p.stops, p.id, p.shape, s.platform " +
                "from stop_pattern sp join pattern p on p.id = sp.pattern join route r on r.id = p.route " +
                "join agency a on a.id = r.agency join stop s on s.id = sp.stop where sp.stop in (${withPlatforms(stopId).joinToString(",")})$filter",
        ) { c ->
            val line = c.lineRef().copy(description = headsignText(c.getString(6), c.getString(3), Mode.of(c.getInt(4))))
            val shape = if (c.isNull(11)) null else c.getInt(11)
            val stop = c.getInt(8)
            val platform = c.getString(12)
            c.getInt(10) to decodePatternStops(c.getBlob(9)).filter { it.stopId == stop }.map { Call(line, shape, it.offset, platform, it.canBoard) }
        }.filter { it.second.isNotEmpty() }.groupBy({ it.first }, { it.second }).mapValues { it.value.flatten() }
    }

    /** Calls made by the trips of one service day that start between [low] and [high] seconds into it. */
    private fun departuresOn(day: LocalDate, calls: Map<Int, List<Call>>, low: Int, high: Int): List<Departure> {
        val start = serviceDayStart(day)
        val number = day.format(DateTimeFormatter.BASIC_ISO_DATE).toInt()
        return calls.keys.chunked(800).flatMap { patterns ->
            db.list(
                "select t.pattern, t.start from trip t join service v on v.id = t.service where t.pattern in (${patterns.joinToString(",")}) " +
                    "and t.start between ? and ? and (v.days >> ?) & 1 and v.start <= ? and v.end >= ?",
                low, high, day.dayOfWeek.value % 7, number, number,
            ) { it.getInt(0) to it.getInt(1) }
        }.flatMap { (pattern, seconds) ->
            val tripStart = start.plusSeconds(seconds.toLong())
            calls.getValue(pattern).map { Departure(it.line, tripStart, tripStart.plusSeconds(it.offset.toLong()), it.shape, it.platform, it.canBoard) }
        }
    }

    /** Trips that call at a stop or any platform of a station, with [from] <= time < [until]. Some only let people off. */
    fun departures(stopId: Int, from: Instant, until: Instant): List<Departure> {
        val calls = callsAt(stopId, null)
        if (calls.isEmpty()) return emptyList()
        val longest = calls.values.maxOf { list -> list.maxOf { it.offset } }
        // Trips that run after midnight belong to the service day before, and long ones may have started then.
        return generateSequence(from.atZone(IsraelZone).toLocalDate().minusDays(2)) { it.plusDays(1) }
            .takeWhile { serviceDayStart(it) < until }
            .flatMap { day ->
                val start = serviceDayStart(day).epochSecond
                departuresOn(day, calls, (from.epochSecond - start - longest).toInt(), (until.epochSecond - start).toInt())
            }
            .filter { it.time >= from && it.time < until }
            .distinctBy { Triple(it.line.routeId, it.tripStart, it.time) }.sortedBy { it.time }.toList()
    }

    /**
     * What to show at a stop now. Reaches back two hours, because a late vehicle must still find its trip,
     * and two days ahead when little is left today, as before Shabbat.
     */
    fun upcoming(stopId: Int, now: Instant): List<Departure> {
        val near = now.plusSeconds(3 * 3600)
        val soon = markLast(departures(stopId, now.minusSeconds(2 * 3600), nextMorning(near))).filter { it.time < near }
        if (soon.count { it.time >= now && it.canBoard } >= 5) return soon
        val ahead = markLast(departures(stopId, near, nextMorning(now.plusSeconds(60 * 3600))))
        return soon + ahead.filter { it.canBoard }.take(15)
    }

    /** Times of a line at a stop on one service day. Buses after midnight are listed under the day before, as the Ministry does. */
    /** [list] must reach the end of its last night. */
    private fun markLast(list: List<Departure>): List<Departure> {
        val last = list.filter { it.canBoard }.groupBy { it.line.key to nextMorning(it.time) }.values.mapTo(HashSet()) { trips -> trips.maxBy { it.time } }
        return list.map { if (it in last) it.copy(isLast = true) else it }
    }

    /** Whether [line] has no later trip from this stop on the night of [time]. */
    fun isLast(stopId: Int, line: LineRef, time: Instant): Boolean =
        departures(stopId, time.plusSeconds(60), nextMorning(time)).none { it.canBoard && it.line.key == line.key }

    fun timesOn(date: LocalDate, stopId: Int, routes: Set<Int>): List<Instant> =
        departuresOn(date, callsAt(stopId, routes), 0, 48 * 3600).filter { it.canBoard }.map { it.time }.distinct().sorted()

    /** Lines, once for each route, that go from one stop to another without a change and leave within [from]..[until]. */
    fun linesBetween(boardAt: Int, alightAt: Int, from: Instant, until: Instant): List<LineRef> {
        val direct = db.list(
            "select p.route, p.stops from stop_pattern a join stop_pattern b on b.pattern = a.pattern join pattern p on p.id = a.pattern where a.stop = ? and b.stop = ?",
            boardAt, alightAt,
        ) { c ->
            val stops = decodePatternStops(c.getBlob(1))
            val board = stops.indexOfFirst { it.stopId == boardAt && it.canBoard }
            c.getInt(0).takeIf { board >= 0 && stops.drop(board + 1).any { it.stopId == alightAt && it.canAlight } }
        }.filterNotNull().toSet()
        if (direct.isEmpty()) return emptyList()
        return departures(boardAt, from, until).filter { it.canBoard && it.line.routeId in direct }.map { it.line }.distinctBy { it.routeId }
    }

    /** Routes that call at exactly these stops, one after the other, on every trip that makes this ride. */
    fun routesThrough(stops: List<Int>): Set<Int> {
        val ways = db.list(
            "select p.route, p.stops from stop_pattern a join stop_pattern b on b.pattern = a.pattern join pattern p on p.id = a.pattern where a.stop = ? and b.stop = ?",
            stops.first(), stops.last(),
        ) { c ->
            val calls = decodePatternStops(c.getBlob(1))
            val board = calls.indexOfFirst { it.stopId == stops.first() && it.canBoard }
            val rest = if (board < 0) emptyList() else calls.drop(board)
            val alight = rest.drop(1).indexOfFirst { it.stopId == stops.last() && it.canAlight } + 1
            if (alight < 1) null else c.getInt(0) to (rest.take(alight + 1).map { it.stopId } == stops)
        }.filterNotNull()
        return ways.groupBy({ it.first }, { it.second }).filterValues { same -> same.all { it } }.keys
    }

    fun path(shapeId: Int): List<GeoPoint> = db.list("select points from shape where id = ?", shapeId) { decodeShape(it.getBlob(0)) }.firstOrNull().orEmpty()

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
                routeIds = all.filter { it.dir == c.dir }.mapTo(HashSet()) { it.route },
                headsign = headsignText(c.headsign, c.dest, line.mode),
                stops = pattern.mapNotNull { p -> byId[p.stopId]?.let { LineStop(it, p.offset / 60) } },
                path = c.shape?.let(::path).orEmpty(),
            )
        }
        return if (directions.isEmpty()) null else Line(line.number, line.mode, line.agency, directions, line)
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
        parent = if (isNull(8)) null else getInt(8),
    )

    private fun Cursor.lineRef() = LineRef(
        routeId = getInt(0),
        number = getString(1),
        mode = Mode.of(getInt(4)),
        agency = getString(5),
        description = describeEnds(getString(2), getString(3)),
        // Trains have neither a number nor a licence, so their ends stand for them.
        key = if (isNull(7) || getString(1).isEmpty()) listOf("", getString(2), getString(3)).joinToString("|")
        else listOf(getString(7), getString(1), getString(5)).joinToString("|"),
    )

    companion object {
        const val SCHEMA = 1
        private const val STOP = "select id, code, name, city, platform, lat, lon, kind, parent from stop"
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
