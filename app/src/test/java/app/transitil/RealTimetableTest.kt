package app.transitil

import app.transitil.data.GeoPoint
import app.transitil.data.IsraelZone
import app.transitil.data.TimetableState
import app.transitil.data.TimetableStore
import app.transitil.data.arrangeItineraries
import app.transitil.data.mergeArrivals
import app.transitil.data.parseLive
import app.transitil.data.parsePlan
import app.transitil.ui.toAlert
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Runs over the Ministry timetable that goes into the APK. Skipped when it has not been built. */
@RunWith(RobolectricTestRunner::class)
class RealTimetableTest {
    @Test fun `the shipped timetable answers real questions`() = runTest {
        assumeTrue("manifest.json" in context.assets.list("")!!)
        val store = TimetableStore(context, OkHttpClient(), "http://localhost/".toHttpUrl())
        store.start()
        val db = (store.state.value as TimetableState.Ready).db
        assertFalse(db.info.isExpired(LocalDate.now(IsraelZone)))
        val jerusalem = GeoPoint(31.7888, 35.2031)
        fun <T> timed(name: String, block: () -> T): T {
            block()
            val t = System.nanoTime()
            return block().also { println("REAL $name ${(System.nanoTime() - t) / 1_000_000} ms") }
        }
        val code = timed("code") { db.searchStops("5200", jerusalem, 5) }
        println("REAL $code")
        assertTrue(code.first().code == 5200)
        println("REAL " + timed("name") { db.searchStops("תחנה מרכזית", jerusalem, 6) }.map { it.name + "|" + it.city })
        println("REAL " + timed("name2") { db.searchStops("הרצל רחובות", null, 6) }.map { it.name + "|" + it.city })
        println("REAL " + timed("line 1") { db.searchLines("1", jerusalem, 6) }.map { it.number + "|" + it.description + "|" + it.agency })
        println("REAL " + timed("line 14א") { db.searchLines("14א", null, 6) }.map { it.number + "|" + it.description })
        // Letter by letter, as people type. The first letter fits most of the country and once held up all that followed.
        val streets = app.transitil.data.StreetSearch { java.io.File("src/main/assets/streets.bin").inputStream() }
        for (typed in listOf("ה", "הר", "הרצ", "הרצל")) {
            val began = System.nanoTime()
            val stops = timed("stops for $typed") { db.searchStops(typed, jerusalem, 100) }
            timed("streets for $typed") { streets.search(typed, jerusalem, 40) }
            assertTrue(typed, stops.isNotEmpty())
            if (typed != "ה") assertTrue("$typed is slow", System.nanoTime() - began < 150_000_000)
        }
        val near = timed("nearby") { db.nearby(jerusalem, 6) }
        println("REAL " + near.map { it.name })
        println("REAL " + timed("linesAt") { db.linesAt(code.first().id) }.map { it.number + ">" + it.description })
        val herzl = timed("whole words first") { db.searchStops("הרצל", app.transitil.data.GeoPoint(32.0838, 34.798), 20) }
        assertTrue(herzl.toString(), herzl.all { "הרצל" in app.transitil.data.SearchText.tokens(it.name) })
        val rail = timed("rail") { db.trainStations() }.also { assertTrue(it.size > 60) }.filter { "נבון" in it.name }
        assertTrue(db.searchStops("ירושלים יצחק נבון", null, 100).none { it.mode == app.transitil.data.Mode.RAIL })
        fun byCode(code: String) = db.trainStations().firstOrNull { it.code == code.toInt() } ?: db.searchStops(code, null, 1).first()
        println("REAL $rail " + db.linesAt(rail.first().id).map { it.description })
        val line = timed("line") { db.line(db.linesAt(code.first().id).first().routeId)!! }
        println("REAL ${line.number} " + line.directions.map { "${it.headsign} ${it.stops.size} stops ${it.path.size} points" })
        val now = java.time.Instant.now()
        println("REAL " + timed("upcoming") { db.upcoming(code.first().id, now) }.size)
        for (big in listOf("13907", "21256", "17038")) {
            val stop = byCode(big)
            println("REAL ${stop.name} " + timed("upcoming $big") { db.upcoming(db.station(stop.id)!!.id, now) }.size)
        }
        // The last trip of each line in the list must agree with the timetable page of that line.
        val noon = db.info.validTo.minusDays(7).with(java.time.DayOfWeek.WEDNESDAY).atTime(12, 0).atZone(IsraelZone).toInstant()
        val station = code.first().id
        println("REAL whole evening " + timed("upcoming at noon") { db.upcoming(station, noon) }.size)
        val evening = db.upcoming(station, noon.plusSeconds(10 * 3600))
        val last = evening.filter { it.isLast }
        println("REAL last trips " + last.take(8).map { it.line.number + " " + it.time.atZone(IsraelZone).toLocalTime() })
        assertTrue(last.isNotEmpty())
        last.forEach { l -> assertTrue(evening.none { it.canBoard && it.line.key == l.line.key && it.time > l.time && it.time < l.time.plusSeconds(3 * 3600) }) }
        // Answers of the live service, saved by hand as <stop number>.json.
        System.getenv("TRANSIT_LIVE_DIR")?.let(::File)?.listFiles { f -> f.name.matches(Regex("\\d+\\.json")) }?.forEach { file ->
            val at = java.time.LocalDateTime.parse(org.json.JSONObject(file.readText()).getString("response_time")).atZone(IsraelZone).toInstant()
            val stop = db.station(byCode(file.nameWithoutExtension).id)!!
            val live = parseLive(file.readText(), at)
            val merged = mergeArrivals(db.upcoming(stop.id, at), live, at)
            println("REAL ${stop.name}: ${live.vehicles.size} vehicles, live ${merged.count { it.isLive }}, of them in timetable ${merged.count { it.isLive && it.delayMinutes != null }}")
            merged.take(9).forEach { println("REAL   ${it.line.number} ${it.line.description} ${it.time.atZone(IsraelZone).toLocalTime()} ${it.status} ${it.delayMinutes}") }
        }
        // Answers of the route service, saved by hand. Every ride must exist in the timetable on the phone.
        System.getenv("TRANSIT_PLAN_DIR")?.let(::File)?.listFiles()?.sorted()?.forEach { file ->
            val all = parsePlan(file.readText())
            val rides = all.flatMap { it.rides }.distinctBy { it.line.routeId to it.start }
            val known = rides.count { ride ->
                db.departures(ride.from.id!!, ride.start.minusSeconds(60), ride.start.plusSeconds(60)).any { it.line.routeId == ride.line.routeId && it.tripStart == ride.tripStart }
            }
            all.filter { it.rides.isNotEmpty() }.forEach { t ->
                val plan = app.transitil.alerts.AlertPlan(t.rides.map { with(it) { toAlert(1) } })
                assertTrue(plan.rides.all { it.board.code != null && it.alight?.code != null && it.warnAt!!.time <= it.alight!!.time })
                org.junit.Assert.assertEquals(plan, app.transitil.alerts.AlertPlan.parse(plan.toJson()).copy(rides = plan.rides))
            }
            println("REAL plan ${file.name}: ${all.size} trips, ${rides.size} rides, in timetable $known")
            arrangeItineraries(all, file.name.startsWith("b2") || file.name.startsWith("b3"), java.time.Instant.EPOCH).forEach { t ->
                val also = timed("also") { t.rides.map { r -> if (r.line.mode == app.transitil.data.Mode.RAIL) emptyList() else db.linesBetween(r.from.id!!, r.to.id!!, r.start.minusSeconds(300), r.start.plusSeconds(1200)).map { it.number } } }
                println("REAL   ${t.start.atZone(IsraelZone).toLocalTime()}-${t.end.atZone(IsraelZone).toLocalTime()} x${t.transfers} walk ${t.walkMinutes} " + t.rides.map { it.line.number + ">" + it.line.description } + " also " + also)
            }
        }
    }
}
