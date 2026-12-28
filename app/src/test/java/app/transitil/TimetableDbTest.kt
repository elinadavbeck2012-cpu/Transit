package app.transitil

import app.transitil.data.GeoPoint
import app.transitil.data.IsraelZone
import app.transitil.data.Mode
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TimetableDbTest {
    private val db = miniDb()
    private val here = GeoPoint(32.0, 34.8)

    @Test fun `nearby shows active stops by distance and the station instead of its platform`() {
        assertEquals(listOf(100, 101, 200), db.nearby(here, 10).map { it.id })
    }

    @Test fun `railway stations are listed only among the trains`() {
        assertEquals(setOf(105, 106), db.trainStations().map { it.id }.toSet())
        assertTrue(db.searchStops("תחנת דרום", null, 5).isEmpty())
        assertTrue(db.searchStops("5007", null, 5).isEmpty())
        assertEquals(106, db.savedStop(106, null)?.id)
    }

    @Test fun `stop search ignores quotes and finds by city and code`() {
        assertEquals(listOf(101), db.searchStops("ביס אמצע", null, 5).map { it.id })
        assertEquals(listOf(101), db.searchStops("אמצע דוגמה", null, 5).map { it.id })
        assertEquals(102, db.searchStops("5003", null, 5).first().id)
        assertTrue(db.searchStops("נטושה", null, 5).isEmpty())
        assertTrue(db.searchStops("%", null, 5).isEmpty())
    }

    @Test fun `line search puts exact and near lines first`() {
        val found = db.searchLines("5", here, 10)
        assertEquals(listOf(10, 13, 12), found.map { it.routeId })
        assertEquals(listOf("5א"), db.searchLines("קו 5א", here, 10).map { it.number })
        assertTrue(db.searchLines("דוגמה", here, 10).isEmpty())
    }

    @Test fun `lines at a stop leave out lines that only end there`() {
        assertEquals(listOf("5", "5א"), db.linesAt(100).map { it.number })
        assertEquals("a station includes its platforms", listOf(11), db.linesAt(200).map { it.routeId })
    }

    @Test fun `line has both directions with the opened one first`() {
        val line = db.line(11)!!
        assertEquals(listOf(11, 10), line.directions.map { it.routeId })
        assertEquals(listOf(102, 101, 100), line.directions[0].stops.map { it.stop.id })
        assertEquals(listOf(0, 5, 10), line.directions[0].stops.map { it.minutesFromStart })
        assertEquals(3, line.directions[0].path.size)
        assertEquals("דוגמה, אלף", line.directions[0].headsign)
        assertNull(db.line(999))
    }

    @Test fun `trains show the last station and have no path`() {
        val train = db.line(20)!!
        assertEquals(Mode.RAIL, train.mode)
        assertEquals("תחנת דרום", train.directions.single().headsign)
        assertTrue(train.directions.single().path.isEmpty())
        assertEquals("תחנת דרום", db.linesAt(105).single().description)
    }

    @Test fun `map data is valid and has no platforms or closed stops`() {
        val features = JSONObject(db.stopsGeoJson()).getJSONArray("features")
        val ids = (0 until features.length()).map { features.getJSONObject(it).getJSONObject("properties").getInt("id") }
        assertEquals(setOf(100, 101, 103, 200), ids.toSet())
    }

    @Test fun `timetable expires the day after its last date`() {
        assertFalse(db.info.isExpired(LocalDate.of(2027, 1, 31)))
        assertTrue(db.info.isExpired(LocalDate.of(2027, 2, 1)))
    }

    @Test fun `the last trip of the night is marked, and only that one`() {
        val day = LocalDate.of(2027, 1, 7)
        val from = day.atTime(5, 0).atZone(IsraelZone).toInstant()
        val until = day.plusDays(1).atTime(4, 0).atZone(IsraelZone).toInstant()
        val all = db.departures(100, from, until).filter { it.canBoard }
        assertTrue(all.isNotEmpty())
        all.groupBy { it.line.key }.values.forEach { trips ->
            val last = trips.maxBy { it.time }
            trips.forEach { assertEquals(it.time == last.time, db.isLast(100, it.line, it.time)) }
            val shown = db.upcoming(100, last.time.minusSeconds(60)).filter { it.line.key == last.line.key && it.time < until }
            assertEquals(listOf(true), shown.filter { it.time >= last.time }.map { it.isLast })
            assertTrue(shown.filter { it.time < last.time }.none { it.isLast })
        }
    }
}
