package app.transitil

import app.transitil.data.GeoPoint
import app.transitil.data.IsraelZone
import app.transitil.data.TimetableState
import app.transitil.data.TimetableStore
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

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
        val near = timed("nearby") { db.nearby(jerusalem, 6) }
        println("REAL " + near.map { it.name })
        println("REAL " + timed("linesAt") { db.linesAt(code.first().id) }.map { it.number + ">" + it.description })
        val rail = timed("rail") { db.searchStops("ירושלים יצחק נבון", null, 3) }
        println("REAL $rail " + db.linesAt(rail.first().id).map { it.description })
        val line = timed("line") { db.line(db.linesAt(code.first().id).first().routeId)!! }
        println("REAL ${line.number} " + line.directions.map { "${it.headsign} ${it.stops.size} stops ${it.path.size} points" })
        println("REAL geojson " + timed("geojson") { db.stopsGeoJson() }.length)
    }
}
