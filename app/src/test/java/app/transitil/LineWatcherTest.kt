package app.transitil

import app.transitil.data.ArrivalStatus
import app.transitil.data.GeoPoint
import app.transitil.data.LineDirection
import app.transitil.data.LineLive
import app.transitil.data.LineRef
import app.transitil.data.LineStop
import app.transitil.data.LineWatcher
import app.transitil.data.LiveSnapshot
import app.transitil.data.LiveVehicle
import app.transitil.data.Mode
import app.transitil.data.RealtimeSource
import app.transitil.data.Stop
import app.transitil.data.stopAhead
import app.transitil.data.stopsToAsk
import app.transitil.data.timesOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant

/** A line of 21 stops, two minutes and about a kilometre apart. All of it is invented. */
@OptIn(ExperimentalCoroutinesApi::class)
class LineWatcherTest {
    private val start = at("2027-01-04T08:00")
    private fun place(i: Int) = GeoPoint(32.0 + i * .01, 34.8)
    private val direction = LineDirection(10, setOf(10, 11), "דוגמה", (0..20).map { LineStop(Stop(100 + it, 5000 + it, "תחנה $it", "דוגמה", "", place(it), Mode.BUS), it * 2) }, emptyList())
    private fun bus(id: String, route: Int = 10, left: Instant = start) = LiveVehicle(id, id, LineRef(route, "5", Mode.BUS, "בדיקה", ""), left, start)
    private fun minute(m: Long) = start.plusSeconds(m * 60)

    @Test fun `times between checked stops are estimates`() {
        val now = minute(10)
        val times = direction.timesOf(bus("a"), mapOf(3 to null, 4 to minute(10), 6 to minute(16), 9 to minute(23)), now)
        assertNull("it has passed", times[3])
        assertEquals(minute(10) to true, times[4]!!.let { it.time to it.checked })
        assertEquals("halfway between 2 and 4 minutes late", minute(13) to false, times[5]!!.let { it.time to it.checked })
        assertEquals(ArrivalStatus.LATE, times[5]!!.status)
        assertEquals(ArrivalStatus.ON_TIME, times[4]!!.status)
        assertEquals(minute(45), times[20]!!.time)
        assertEquals("another variant may skip stops", setOf(4, 6), direction.timesOf(bus("a", 11), mapOf(4 to minute(10), 6 to minute(16)), now).keys)
    }

    @Test fun `it asks about few stops, near ones first`() {
        assertEquals(listOf(4, 5, 6, 8, 11, 17), direction.stopsToAsk(5))
        assertEquals(listOf(0, 1, 3, 6, 12), direction.stopsToAsk(0))
        assertEquals(listOf(19, 20), direction.stopsToAsk(20))
        assertEquals(7, direction.stopAhead(place(5)))
        assertEquals(20, direction.stopAhead(place(20)))
        val loop = direction.copy(stops = direction.stops + LineStop(direction.stops[5].stop, 42) + LineStop(direction.stops[2].stop, 46))
        assertEquals("the later pass", 22, loop.stopAhead(place(5)))
    }

    /** Bus "a" is at stop 5.5 with the user, "b" is further behind. Both are three minutes late. */
    private inner class Source(val clock: () -> Instant) : RealtimeSource {
        var fail = false
        var asked = 0
        private val left = mapOf("a" to start, "b" to minute(8))
        override suspend fun arrivals(stopCode: Int): LiveSnapshot {
            asked++
            if (fail) throw IOException("down")
            val i = stopCode - 5000
            val all = left.map { (id, t) -> bus(id, left = t).copy(expected = t.plusSeconds((i * 2 + 3) * 60L)) }
            return LiveSnapshot(clock(), all.filter { it.expected >= clock() })
        }
        override suspend fun position(vehicle: LiveVehicle, stopCode: Int) = if (vehicle.journey == "a") place(5).copy(lat = 32.055) else place(1)
    }

    @Test fun `the nearest bus is followed, and the next one for a chosen stop`() = runTest {
        val clock = { minute(14).plusMillis(currentTime) }
        val source = Source(clock)
        val me = MutableStateFlow<GeoPoint?>(null)
        val seen = mutableListOf<LineLive>()
        val job = launch { LineWatcher(source, clock).follow(direction, null, me, MutableSharedFlow()).toList(seen) }
        runCurrent()
        assertEquals(LineLive.NeedsLocation, seen.last())
        assertEquals(0, source.asked)
        me.value = place(5).copy(lat = 32.054)
        runCurrent()
        val first = seen.last() as LineLive.Bus
        assertEquals("a", first.vehicle.journey)
        assertEquals(6, first.times.keys.min())
        assertEquals(minute(15), first.times[6]!!.time)
        assertTrue(first.times[6]!!.checked)
        assertFalse(first.times[20]!!.checked)
        assertTrue("within the limit of the source", source.asked <= 7)
        advanceTimeBy(65_000)
        runCurrent()
        assertEquals("its minute has begun, but it may not be there yet", 6, (seen.last() as LineLive.Bus).times.keys.min())
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals("it moved on", 7, (seen.last() as LineLive.Bus).times.keys.min())
        source.fail = true
        advanceTimeBy(80_000)
        runCurrent()
        assertTrue(seen.last() is LineLive.Bus)
        advanceTimeBy(40_000)
        runCurrent()
        assertEquals("old times are not shown as live", LineLive.Unavailable, seen.last())
        job.cancel()
    }

    @Test fun `a chosen stop gets the next bus that comes to it`() = runTest {
        val clock = { minute(14).plusMillis(currentTime) }
        val seen = mutableListOf<LineLive>()
        val job = launch { LineWatcher(Source(clock), clock).follow(direction, 3, MutableStateFlow(null), MutableSharedFlow()).toList(seen) }
        runCurrent()
        val bus = seen.last() as LineLive.Bus
        assertEquals("b", bus.vehicle.journey)
        assertEquals(minute(17), bus.times[3]!!.time)
        job.cancel()
    }
}
