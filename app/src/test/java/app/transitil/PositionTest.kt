package app.transitil

import androidx.lifecycle.viewModelScope
import app.transitil.alerts.PhoneAlerts
import app.transitil.data.AppUpdates
import app.transitil.data.GeoPoint
import app.transitil.data.Itinerary
import app.transitil.data.LiveSnapshot
import app.transitil.data.LiveVehicle
import app.transitil.data.Place
import app.transitil.data.RealtimeSource
import app.transitil.data.RoutePlanner
import app.transitil.data.TimetableStore
import app.transitil.data.UserDb
import app.transitil.location.LocationSource
import app.transitil.location.Position
import app.transitil.location.current
import app.transitil.ui.AppViewModel
import app.transitil.ui.RouteRequest
import app.transitil.ui.RouteState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PositionTest {
    private val start = Instant.parse("2026-12-31T21:00:00Z")
    private val a = GeoPoint(32.0, 34.80)
    private val b = GeoPoint(32.0, 34.83)

    private var db: UserDb? = null

    /** The view model must be done with the database before it goes. Otherwise its error would fail another test. */
    @After fun stop() {
        db?.let {
            val work = vm.viewModelScope.coroutineContext.job
            work.cancel()
            until("still working") { work.isCompleted }
            it.close()
        }
        context.deleteDatabase("user.db")
    }

    /** What [current] picks from positions of (seconds until it comes, age, accuracy, place), and after how many seconds. */
    private fun pick(vararg given: List<Any>): Pair<GeoPoint, Long> {
        var answer: Pair<GeoPoint, Long>? = null
        runTest {
            val now = { start.plusMillis(currentTime) }
            val positions = flow {
                given.forEach { (wait, age, accuracy, point) ->
                    delay((wait as Int) * 1000L)
                    emit(Position(point as GeoPoint, now().minusSeconds((age as Int).toLong()), (accuracy as Int).toFloat()))
                }
                awaitCancellation()
            }.stateIn(backgroundScope, SharingStarted.Eagerly, null).filterNotNull()
            answer = positions.current(now = now).point to currentTime / 1000
        }
        return answer!!
    }

    @Test fun `a route waits for a new position instead of starting from an old one`() {
        assertEquals("a good one is used at once", a to 0L, pick(listOf(0, 2, 20, a)))
        assertEquals("from a minute ago", b to 3L, pick(listOf(0, 60, 20, a), listOf(3, 0, 20, b)))
        assertEquals("from far away", b to 3L, pick(listOf(0, 0, 1500, a), listOf(3, 0, 20, b)))
    }

    @Test fun `without a good position the best one is used`() {
        assertEquals(b to 8L, pick(listOf(0, 110, 20, a), listOf(2, 0, 800, b)))
        assertEquals(a to 8L, pick(listOf(0, 40, 20, a), listOf(2, 0, 3000, b)))
        assertEquals("the first that comes, however late", a to 20L, pick(listOf(20, 0, 900, a)))
    }

    private var here = a
    private val origins = mutableListOf<GeoPoint>()
    private val vm by lazy {
        val user = UserDb.open(context).also { db = it }
        AppViewModel(object : Services by (Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Services::class.java)) { _, m, _ -> error(m.name) } as Services) {
            override val timetable = TimetableStore(context, OkHttpClient(), "http://localhost/".toHttpUrl())
            override val favorites = user.favorites()
            override val alerts = PhoneAlerts(context)
            override val updates = AppUpdates(context, OkHttpClient(), "http://localhost/".toHttpUrl(), 1)
            override val realtime = object : RealtimeSource {
                override suspend fun arrivals(stopCode: Int): LiveSnapshot = throw IOException("down")
                override suspend fun position(vehicle: LiveVehicle, stopCode: Int): GeoPoint? = null
            }
            override val location = object : LocationSource {
                override fun hasPermission() = true
                override fun isEnabled() = true
                override fun updates(): Flow<Position> = flow { emit(Position(here, Instant.now(), 10f)); awaitCancellation() }
            }
            override val routes = object : RoutePlanner {
                override suspend fun plan(from: GeoPoint, to: GeoPoint, time: Instant, arriveBy: Boolean): List<Itinerary> { origins += from; return emptyList() }
                override suspend fun planTrains(from: Int, to: Int, time: Instant, arriveBy: Boolean) = emptyList<Itinerary>()
            }
        })
    }

    private fun idle(millis: Long) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(millis))
    }
    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!check() && System.currentTimeMillis() < end) { idle(1); Thread.sleep(10) }
        assertTrue(what, check())
    }

    @Test fun `after the app was closed a route starts from the new place`() {
        val to = Place("יעד", "", GeoPoint(32.1, 34.8))
        vm.setRoute(RouteRequest(to))
        until("no route") { vm.routeState.value is RouteState.Found }
        // Nothing follows the location any more. The user goes elsewhere, comes back and looks for a route.
        idle(3_500)
        until("still remembered") { vm.location.value == null }
        here = b
        vm.setRoute(RouteRequest(to))
        until("no second route") { origins.size == 2 }
        assertEquals(listOf(a, b), origins)
    }

    @Test fun `a route on screen is looked for again when the app comes back`() {
        val to = Place("יעד", "", GeoPoint(32.1, 34.8))
        vm.setRoute(RouteRequest(to))
        until("no route") { vm.routeState.value is RouteState.Found }
        val now = Instant.now()
        vm.routeShown(now.plusSeconds(300))
        idle(100)
        assertEquals("back from another screen of the app", 1, origins.size)
        vm.left(now.plusSeconds(5))
        vm.routeShown(now.plusSeconds(10))
        idle(100)
        assertEquals("only a quick look elsewhere", 1, origins.size)
        idle(3_500)
        here = b
        vm.routeShown(now.plusSeconds(60))
        until("not looked for again") { origins.size == 2 }
        assertEquals(b, origins.last())
    }
}
