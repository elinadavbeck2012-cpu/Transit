package app.transitil

import app.transitil.data.GeoPoint
import app.transitil.data.SavedLine
import app.transitil.data.SavedStop
import app.transitil.data.UserDb
import app.transitil.data.Mode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FavoritesTest {
    private val db = miniDb()
    private val here = GeoPoint(32.0, 34.8)
    @After fun stop() { db.close(); context.deleteDatabase("user.db") }

    @Test fun `favourites survive a restart, in the order they were added`() = runBlocking {
        val first = UserDb.open(context)
        first.favorites().add(SavedStop(7, 70, "שנייה", "", 2))
        first.favorites().add(SavedStop(9, 90, "ראשונה", "", 1))
        first.favorites().add(SavedLine("1|5|א", "5", Mode.BUS, "א", "", 1))
        first.close()
        val second = UserDb.open(context)
        assertEquals(listOf(9, 7), second.favorites().stops().first().map { it.id })
        second.favorites().removeStop(9)
        second.favorites().removeLine("1|5|א")
        assertEquals(listOf(7), second.favorites().stops().first().map { it.id })
        assertTrue(second.favorites().lines().first().isEmpty())
        second.close()
    }

    @Test fun `one key stands for all directions of a line`() {
        val line = db.searchLines("5", null, 10).first { it.number == "5" }
        val whole = db.line(line.routeId)!!
        assertTrue(whole.directions.size > 1)
        whole.directions.forEach { assertEquals(line.key, db.line(it.routeId)!!.ref!!.key) }
        assertEquals(line.number, db.lineByKey(line.key)!!.number)
        // The same line as it appears in the list of a stop.
        val stop = whole.directions[0].stops[0].stop
        assertTrue(db.linesAt(stop.parent ?: stop.id).any { it.key == line.key })
    }

    @Test fun `every line and train can be found again by its key`() {
        val all = db.nearby(here, 50).flatMap { db.linesAt(it.id) }.distinctBy { it.key }
        assertTrue(all.any { it.mode == Mode.RAIL })
        all.forEach { assertEquals(it.key, db.lineByKey(it.key)?.key) }
        assertNull(db.lineByKey("999999|5|אין"))
        assertNull(db.lineByKey("broken"))
    }

    @Test fun `a stop is found by its sign when its id changed`() {
        val stop = db.nearby(here, 1).single()
        assertEquals(stop, db.savedStop(stop.id, stop.code))
        assertEquals(stop, db.savedStop(-5, stop.code))
        assertNull(db.savedStop(-5, 999_999))
        assertNotNull(db.savedStop(stop.id, null))
    }
}
