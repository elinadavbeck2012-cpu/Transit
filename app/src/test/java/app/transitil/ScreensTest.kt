package app.transitil

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.height
import app.transitil.ui.StationPicker
import app.transitil.ui.TrainsState
import app.transitil.ui.TrainsScreen
import app.transitil.data.Stop
import androidx.compose.ui.test.performTextInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import app.transitil.alerts.AlertPlan
import app.transitil.alerts.AlertRide
import app.transitil.alerts.AlertSettings
import app.transitil.alerts.AlertStop
import app.transitil.data.AppCheck
import app.transitil.data.AppRelease
import app.transitil.data.AppUpdateState
import app.transitil.data.Arrival
import app.transitil.data.ArrivalStatus
import app.transitil.data.GeoPoint
import app.transitil.data.Itinerary
import app.transitil.data.Leg
import app.transitil.data.LiveState
import app.transitil.data.LiveVehicle
import app.transitil.data.Place
import app.transitil.data.PlaceIcon
import app.transitil.data.RecentPlace
import app.transitil.data.RestDay
import app.transitil.data.SavedLine
import app.transitil.data.SavedPlace
import app.transitil.data.SavedStop
import app.transitil.data.StopArrivals
import app.transitil.data.TimetableState
import app.transitil.data.UpdateResult
import app.transitil.data.stopNear
import app.transitil.ui.AboutScreen
import app.transitil.ui.AlertButtons
import app.transitil.ui.Boarding
import app.transitil.ui.FavoriteLine
import app.transitil.ui.FavoriteStop
import app.transitil.ui.FavoritesScreen
import app.transitil.ui.FavoritesState
import app.transitil.ui.HomeScreen
import app.transitil.ui.LineScreen
import app.transitil.ui.LineState
import app.transitil.ui.LocalAlerts
import app.transitil.ui.LocalMapEnabled
import app.transitil.ui.LocalStars
import app.transitil.ui.NearPlaceScreen
import app.transitil.ui.StopScreen
import app.transitil.ui.NearbyState
import app.transitil.ui.NearbyStop
import app.transitil.ui.PlaceDraft
import app.transitil.ui.PlaceScreen
import app.transitil.ui.PlacesStatus
import app.transitil.ui.RouteRequest
import app.transitil.ui.RouteScreen
import app.transitil.ui.RouteState
import app.transitil.ui.SearchResults
import app.transitil.ui.SearchScreen
import app.transitil.ui.Stars
import app.transitil.ui.StopDetails
import app.transitil.ui.TransitTheme
import app.transitil.ui.TripScreen
import app.transitil.ui.draft
import app.transitil.ui.toAlert
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Duration
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screens over the invented mini timetable. Pictures go to app/build/screens and are not committed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h860dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()
    private val db = miniDb()
    private val here = GeoPoint(32.0, 34.8)
    private val none = PaddingValues()
    private val nearby = db.nearby(here, 6).map { NearbyStop(it, it.point.metersTo(here).toInt(), db.linesAt(it.id)) }

    private fun show(name: String, dark: Boolean = true, font: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalMapEnabled provides false, LocalDensity provides Density(LocalDensity.current.density, font)) {
                TransitTheme(dark) { Surface { content() } }
            }
        }
        compose.onRoot().captureRoboImage("build/screens/$name.png")
    }

    @Composable private fun Home(state: NearbyState, timetable: TimetableState = TimetableState.Ready(db), blocked: Boolean = false,
        arrivals: Map<Int, StopArrivals> = emptyMap(), today: LocalDate = LocalDate.of(2027, 1, 5), ask: () -> Unit = {}, download: () -> Unit = {}) =
        HomeScreen(timetable, state, arrivals, false, blocked, none, {}, {}, {}, ask, {}, {}, download, today)

    @Test fun home() = show("home") { Home(NearbyState.Found(nearby), arrivals = mapOf(100 to arrivals())) }
    @Test fun homeLight() = show("home-light", dark = false) { Home(NearbyState.Found(nearby), arrivals = mapOf(100 to arrivals())) }
    @Test fun homeLargeText() = show("home-large", font = 2f) { Home(NearbyState.Found(nearby), arrivals = mapOf(100 to arrivals())) }

    @Test fun homeWithoutPermission() {
        var asked = 0
        show("home-permission") { Home(NearbyState.NeedsPermission, ask = { asked++ }) }
        compose.onNodeWithText("אישור גישה למיקום").performClick()
        assertEquals(1, asked)
    }

    @Test fun homeWithoutTimetable() {
        var downloads = 0
        show("home-missing") { Home(NearbyState.Locating, TimetableState.Missing, download = { downloads++ }) }
        compose.onNodeWithText("הורדה").performClick()
        assertEquals(1, downloads)
    }

    @Test fun homeExpired() {
        show("home-expired") { Home(NearbyState.LocationOff, today = LocalDate.of(2027, 3, 1)) }
        compose.onNodeWithText("תוקף לוחות הזמנים פג", substring = true).assertIsDisplayed()
    }

    private fun results(status: PlacesStatus) = SearchResults(
        "אלף", db.searchLines("5", here, 5), db.searchStops("אלף", here, 5),
        if (status == PlacesStatus.DONE) listOf(Place("אלף 10", "דוגמה", here)) else emptyList(), status,
    )

    @Test fun search() = show("search") { SearchScreen("אלף", results(PlacesStatus.DONE), none, {}, {}, {}, {}, {}, {}) }

    @Test fun searchOffline() {
        var retries = 0
        show("search-offline") { SearchScreen("אלף", results(PlacesStatus.UNAVAILABLE), none, {}, {}, {}, {}, {}, { retries++ }) }
        compose.onNodeWithText("ניסיון נוסף").performClick()
        assertEquals(1, retries)
    }

    @Test fun searchHouseNumber() {
        val places = listOf(Place("אלף 10", "דוגמה", here), Place("אלף 10", "דוגמה אחרת" + app.transitil.ui.ESTIMATED, here))
        show("search-house") {
            SearchScreen("אלף 10", results(PlacesStatus.LOADING).copy(places = places, house = "10"), none, {}, {}, {}, {}, {}, {})
        }
        compose.onNodeWithText("מיקום משוער", substring = true).assertIsDisplayed()
        compose.onNodeWithText("בודק אם מספר הבית", substring = true).assertExists()
    }

    @Test fun searchShowsMore() {
        val stop = nearby.first().stop
        val stops = (1..12).map { stop.copy(id = 9000 + it, name = "אלף/רחוב $it") }
        show("search-more") { SearchScreen("אלף", results(PlacesStatus.DONE).copy(stops = stops, lines = emptyList()), none, {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("אלף/רחוב 4").assertDoesNotExist()
        compose.onNodeWithText("ראה עוד (10)").performClick()
        compose.onNodeWithText("אלף/רחוב 12").assertExists()
        compose.onNodeWithText("הצג פחות").assertExists()
    }

    /** What is left of a phone's screen above its keyboard. Pressing search only closes the keyboard, so both lists must begin here. */
    @Test fun addressesAndStopsFitAboveTheKeyboard() {
        val stop = nearby.first().stop
        val stops = (1..12).map { stop.copy(id = 9000 + it, name = "אלף/רחוב $it") }
        val places = (1..9).map { Place("רחוב $it", "דוגמה", here) }
        show("search-keyboard") {
            Box(Modifier.height(470.dp)) {
                SearchScreen("אלף", SearchResults("אלף", stops = stops, places = places, placesStatus = PlacesStatus.LOADING, addressesFirst = true), none, {}, {}, {}, {}, {}, {})
            }
        }
        compose.onNodeWithText("רחוב 1").assertIsDisplayed()
        compose.onNodeWithText("רחוב 2").assertIsDisplayed()
        compose.onNodeWithText("אלף/רחוב 1").assertIsDisplayed()
    }

    @Test fun searchBeforeTheFirstAnswer() {
        show("search-working") { SearchScreen("א", SearchResults(), none, {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("מחפש…").assertIsDisplayed()
    }

    @Test fun searchNothing() {
        show("search-empty") { SearchScreen("קקק", SearchResults("קקק", placesStatus = PlacesStatus.DONE), none, {}, {}, {}, {}, {}, {}) }
        compose.onNodeWithText("לא נמצאו תוצאות", substring = true).assertIsDisplayed()
    }

    private val now = at("2027-01-05T07:58")

    /** One of each state, all invented. */
    private fun arrivals(live: LiveState = LiveState.OK, withLive: Boolean = true): StopArrivals {
        val line = db.linesAt(100).first()
        fun one(minutes: Long, status: ArrivalStatus, delay: Int? = null) = Arrival(line, now.plusSeconds(minutes * 60 + 5), status, now, delay)
        return StopArrivals(
            100, if (withLive) listOf(
                one(0, ArrivalStatus.ON_TIME, 0), one(4, ArrivalStatus.LATE, 5), one(8, ArrivalStatus.OFF_ROUTE, 1),
                one(17, ArrivalStatus.SCHEDULED), one(26, ArrivalStatus.ON_TIME, -3), one(1100, ArrivalStatus.SCHEDULED).copy(isLast = true),
            ) else listOf(one(17, ArrivalStatus.SCHEDULED)), live, if (withLive) now.minusSeconds(12) else null, now,
        )
    }

    @Composable private fun Stop(state: StopArrivals, onLine: (Int?) -> Unit = {}, onRefresh: () -> Unit = {}) =
        StopScreen(StopDetails(db.stop(100)!!, db.linesAt(100)), state, none, {}, { _, stop -> onLine(stop) }, onRefresh, {})

    @Test fun stopPanel() {
        var opened: Int? = null
        var refreshed = 0
        show("stop") { Stop(arrivals(), { opened = it }, { refreshed++ }) }
        compose.onNodeWithText("זמן אמת נבדק לפני 10 שנ׳").assertIsDisplayed()
        compose.onNodeWithContentDescription("סטה מהמסלול", substring = true).assertIsDisplayed()
        compose.onNodeWithText("פירוט").performClick()
        compose.onNodeWithText("זמן אמת · מתעכב, איחור של 5 דק׳").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/screens/stop-open.png")
        compose.onNodeWithText("רענון").performClick()
        assertEquals(1, refreshed)
        compose.onNodeWithText("זמן אמת · בזמן").performClick()
        assertEquals(100, opened)
        compose.onNodeWithText("כל הקווים").performClick()
        compose.onNodeWithContentDescription("קו 5א").assertExists()
    }

    @Test fun stopPanelLight() = show("stop-light", dark = false) { Stop(arrivals()) }

    @Test fun stopPanelWithoutLive() {
        show("stop-offline") { Stop(arrivals(LiveState.UNAVAILABLE, false)) }
        compose.onNodeWithText("אין זמן אמת כרגע. הזמנים לפי לוח הזמנים.").assertIsDisplayed()
        compose.onNodeWithText("לפי לוח זמנים").assertIsDisplayed()
    }

    @Test fun stopsNearPlace() {
        var opened: Int? = null
        show("place", dark = false) { NearPlaceScreen(Place("אלף 10", "דוגמה", here), nearby, none, {}) { opened = it.id } }
        compose.onNodeWithText("אלף 10").assertIsDisplayed()
        compose.onNodeWithText(nearby[0].stop.name).performClick()
        assertEquals(nearby[0].stop.id, opened)
    }

    @Test fun stopWhileLoading() = show("stop-loading") { StopScreen(null, null, none, {}, { _, _ -> }, {}, {}) }

    @Test fun line() {
        show("line") { LineScreen(LineState.Found(db.line(10)!!), true, null, none, onBack = {}, onStop = {}, onAbout = {}) }
        compose.onNodeWithText("לכיוון דוגמה, בית").assertIsDisplayed()
        compose.onNodeWithText("אמצע", substring = true).assertIsDisplayed()
    }

    /** The first stop is behind the bus, the next one was checked, and what follows is an estimate. */
    @Test fun lineFollowsTheNearestBus() {
        val line = db.line(10)!!
        val vehicle = LiveVehicle("j", "1", line.ref!!.copy(routeId = 10), now.minusSeconds(300), now)
        val times = mapOf(1 to app.transitil.data.StopTime(now.plusSeconds(70), true, ArrivalStatus.ON_TIME), 2 to app.transitil.data.StopTime(now.plusSeconds(400), false, ArrivalStatus.ON_TIME))
        val bus = app.transitil.data.LineLive.Bus(vehicle, times, now.minusSeconds(10), now)
        show("line-live") { LineScreen(LineState.Found(line), true, null, none, live = { _, _ -> kotlinx.coroutines.flow.flowOf(bus) }, onBack = {}, onStop = {}, onAbout = {}) }
        compose.onNodeWithText("1 דק׳", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("בזמן", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("בערך 6 דק׳", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun lineFromStop() {
        show("line-from-stop", dark = false) {
            LineScreen(
                LineState.Found(db.line(10)!!), false, null, none, Boarding(setOf(100), arrivals()), { d, s, r -> db.timesOn(d, s, r) },
                LocalDate.of(2027, 1, 7), {}, {}, {},
            )
        }
        compose.onNodeWithText("התחנה שלך").assertIsDisplayed()
        compose.onNodeWithText("בעוד 2 תחנות").assertIsDisplayed()
        compose.onNodeWithText("לוח זמנים").performClick()
        compose.onRoot().captureRoboImage("build/screens/line-timetable.png")
        compose.onNodeWithText("01:10", substring = true).assertExists()
        compose.onNodeWithText("שבת").performClick()
        compose.onNodeWithText("אין נסיעות של הקו ביום הזה.").assertExists()
    }

    private fun trip(minutes: Long = 5) = plan(minutes).first()
    private val place = Place("אלף 10", "דוגמה", here)

    private fun ride(status: ArrivalStatus, delay: Int): Map<Int, StopArrivals> {
        val first = trip().rides.first()
        return mapOf(100 to StopArrivals(100, listOf(Arrival(first.line, first.start.plusSeconds(delay * 60L), status, first.tripStart, delay)), LiveState.OK, now.minusSeconds(12), now))
    }

    @Composable private fun Route(state: RouteState, request: RouteRequest = RouteRequest(place), arrivals: Map<Int, StopArrivals> = emptyMap(),
        change: (RouteRequest) -> Unit = {}, open: (Itinerary) -> Unit = {}, retry: () -> Unit = {}, ask: () -> Unit = {}) =
        RouteScreen(request, state, arrivals, false, none, {}, change, {}, {}, open, retry, ask, {}, {}, {}, {}, now)

    @Test fun route() {
        var opened: Itinerary? = null
        val walk = Itinerary(listOf(trip().legs.first().let { (it as Leg.Walk).copy(end = it.start.plusSeconds(2400)) }))
        show("route", dark = false) { Route(RouteState.Found(listOf(trip(), walk), now), arrivals = ride(ArrivalStatus.LATE, 4), open = { opened = it }) }
        compose.onNodeWithText("מגיע ראשון", substring = true).assertIsDisplayed()
        compose.onNodeWithText("המיקום שלי").assertIsDisplayed()
        compose.onNodeWithContentDescription("זמן אמת · מתעכב, איחור של 4 דק׳", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("כל הדרך ברגל", substring = true).assertIsDisplayed()
        compose.onNodeWithText("מגיע ראשון", substring = true).performClick()
        assertEquals(trip(), opened)
    }

    @Test fun routeLargeText() = show("route-large", font = 2f) { Route(RouteState.Found(listOf(trip()), now)) }

    @Test fun routeTomorrow() {
        show("route-gap") { Route(RouteState.Found(listOf(trip(26 * 60)), now)) }
        compose.onNodeWithText("אין נסיעה מוקדמת יותר", substring = true).assertIsDisplayed()
    }

    @Test fun routeStates() {
        var state by mutableStateOf<RouteState>(RouteState.NeedsPermission)
        var asked = 0
        var retried = 0
        show("route-permission") { Route(state, ask = { asked++ }, retry = { retried++ }) }
        compose.onNodeWithText("אישור גישה למיקום").performClick()
        assertEquals(1, asked)
        state = RouteState.Unavailable
        compose.onNodeWithText("ניסיון נוסף").performClick()
        assertEquals(1, retried)
        state = RouteState.Found(emptyList(), now)
        compose.onNodeWithText("לא נמצא מסלול", substring = true).assertIsDisplayed()
    }

    @Test fun routeTimeAndSwap() {
        var request by mutableStateOf(RouteRequest(place, Place("בית", "דוגמה", here)))
        show("route-form") { Route(RouteState.Loading, request, change = { request = it }) }
        compose.onNodeWithContentDescription("החלפה בין מוצא ליעד").performClick()
        assertEquals("בית", request.to.name)
        compose.onNodeWithText("הגעה עד שעה").performClick()
        compose.onNodeWithText("רביעי").performClick()
        compose.onNode(isDialog()).captureRoboImage("build/screens/route-time.png")
        compose.onNodeWithText("אישור").performClick()
        assertEquals(true, request.arriveBy)
        assertEquals(at("2027-01-06T07:58"), request.time)
        compose.onNodeWithText("הגעה עד: מחר", substring = true).assertIsDisplayed()
    }

    @Test fun tripDetails() {
        var line: Int? = null
        show("trip", dark = false) { TripScreen(trip(), "אלף 10", ride(ArrivalStatus.LATE, 12), false, null, none, {}, { _, stop -> line = stop }, {}, {}, now) }
        compose.onNodeWithText("לצאת ב-", substring = true).assertIsDisplayed()
        compose.onNodeWithText("האיחור עלול", substring = true).assertExists()
        compose.onNodeWithText("הצגת התחנות").performScrollTo().performClick()
        compose.onNodeWithText("בי\"ס אמצע", substring = true).assertExists()
        compose.onAllNodesWithText("מיקום הקו, תחנות ולוח זמנים")[0].performScrollTo().performClick()
        assertEquals(100, line)
    }

    @Test fun about() = show("about") { AboutScreen(TimetableState.Ready(db), false, UpdateResult.UNAVAILABLE, AppUpdateState.None, AppCheck.UP_TO_DATE, false, none, {}, {}, {}, {}, {}) }

    @Test fun appUpdate() {
        var state by mutableStateOf<AppUpdateState>(AppUpdateState.Available(AppRelease(9, "9.0.0", "a.apk", 30_000_000, "")))
        var installs = 0
        val release = (state as AppUpdateState.Available).release
        show("app-update") {
            HomeScreen(TimetableState.Ready(db), NearbyState.Found(nearby), emptyMap(), false, false, none, {}, {}, {}, {}, {}, {}, {},
                LocalDate.of(2027, 1, 5), state, onInstall = { installs++ })
        }
        compose.onNodeWithText("עדכון האפליקציה").performClick()
        state = AppUpdateState.Downloading(release, 40)
        compose.onNodeWithText("מוריד את הגרסה החדשה: 40%").assertExists()
        state = AppUpdateState.Installing(release)
        compose.onNodeWithText("ניסיון נוסף").performClick()
        state = AppUpdateState.Failed(release)
        compose.onNodeWithText("ניסיון נוסף").performClick()
        assertEquals(3, installs)
    }

    private val savedStops = nearby.take(2).map { FavoriteStop(SavedStop(it.stop.id, it.stop.code, it.stop.name, it.stop.city, 0), StopDetails(it.stop, it.lines)) } +
        FavoriteStop(SavedStop(-1, 1, "תחנה שבוטלה", "", 0), null)
    private val savedLines = nearby.flatMap { it.lines }.distinctBy { it.key }.take(3).map { FavoriteLine(SavedLine(it.key, it.number, it.mode, it.agency, it.description, 0), it) }

    @Test fun favorites() {
        var opened = 0
        var unstarred = 0
        val state = FavoritesState(savedStops, savedLines, true)
        show("favorites") {
            CompositionLocalProvider(LocalStars provides Stars(state.stopIds, state.lineKeys, { unstarred++ }, { unstarred++ })) {
                FavoritesScreen(state, mapOf(100 to arrivals()), none, { opened++ }, { opened++ }, {})
            }
        }
        compose.onNodeWithText("לא נמצא בלוח הזמנים הנוכחי").assertExists()
        compose.onNodeWithContentDescription("הסרה מהמועדפים: " + nearby[0].stop.name).performClick()
        assertEquals(1 to 0, unstarred to opened)
        compose.onNodeWithText(nearby[0].stop.name).performClick()
        assertEquals(1, opened)
    }

    @Test fun favoritesEmptyAndLarge() = show("favorites-empty", font = 2f) { FavoritesScreen(FavoritesState(emptyList(), emptyList(), true), emptyMap(), none, {}, {}, {}) }

    @Test fun homeWithStars() = show("home-stars", dark = false) {
        CompositionLocalProvider(LocalStars provides Stars(setOf(nearby[0].stop.id), emptySet(), {}, {})) {
            Home(NearbyState.Found(nearby), arrivals = mapOf(100 to arrivals()))
        }
    }

    @Test fun homeWithStarsLarge() = show("home-stars-large", font = 2f) {
        CompositionLocalProvider(LocalStars provides Stars(setOf(nearby[0].stop.id), emptySet(), {}, {})) { Home(NearbyState.Found(nearby)) }
    }

    @Test fun starsOnLineAndStop() {
        val line = db.line(db.searchLines("5", null, 1).single().routeId)!!
        val stars = Stars(setOf(nearby[0].stop.id), setOf(line.ref!!.key), {}, {})
        show("line-stars") {
            CompositionLocalProvider(LocalStars provides stars) {
                Column {
                    Box(Modifier.weight(1f)) { LineScreen(LineState.Found(line), true, null, none, onBack = {}, onStop = {}, onAbout = {}) }
                    Box(Modifier.weight(1f)) {
                        StopScreen(StopDetails(nearby[0].stop, nearby[0].lines), null, none, {}, { _, _ -> }, {}, {})
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("הסרה מהמועדפים: קו 5").assertExists()
    }

    private val saved = listOf(
        SavedPlace(1, "בית", PlaceIcon.HOME, "אלף 10", "דוגמה", 32.0, 34.8), SavedPlace(2, "בית ספר", PlaceIcon.SCHOOL, "בית 3", "דוגמה", 32.1, 34.8),
    )

    @Test fun homeWithPlaces() {
        var chosen: Place? = null
        show("home-places", dark = false) {
            HomeScreen(TimetableState.Ready(db), NearbyState.Found(nearby), emptyMap(), false, false, none, {}, {}, {}, {}, {}, {}, {},
                LocalDate.of(2027, 1, 5), places = saved, onPlace = { chosen = it })
        }
        compose.onNodeWithText("בית ספר").performClick()
        assertEquals(Place("בית ספר", "בית 3", GeoPoint(32.1, 34.8)), chosen)
    }

    @Test fun placeEditing() {
        var draft by mutableStateOf(PlaceDraft(0, "בית", PlaceIcon.HOME, null))
        var saves = 0
        show("place-edit") { PlaceScreen(draft, none, { draft = it }, { draft = draft.copy(address = place) }, {}, { saves++ }, {}) }
        compose.onNodeWithText("שמירה").performClick()
        assertEquals("no address yet", 0, saves)
        compose.onNodeWithText("בחירת כתובת").performClick()
        compose.onNodeWithContentDescription("עבודה").performClick()
        assertEquals("עבודה", draft.name)
        compose.onNodeWithContentDescription("כדורסל").performClick()
        assertEquals(PlaceIcon.BASKETBALL, draft.icon)
        draft = draft.copy(name = "חוג")
        compose.onNodeWithContentDescription("קניון").performClick()
        assertEquals("a name of the user's own stays", "חוג", draft.name)
        compose.onNodeWithText("שמירה").performClick()
        assertEquals(1, saves)
    }

    @Test fun favoritesOrder() {
        val moves = mutableListOf<Pair<Int, Boolean>>()
        val places = saved + SavedPlace(3, "קניון", PlaceIcon.MALL, "אלף 3", "דוגמה", 32.0, 34.8) + SavedPlace(4, "סניף", PlaceIcon.PEOPLE, "ליד אלף, דוגמה", "", 32.0, 34.8)
        show("favorites-order") {
            FavoritesScreen(FavoritesState(emptyList(), emptyList(), true), emptyMap(), none, {}, {}, {}, places = places, onMovePlace = { p, later -> moves += p.id to later })
        }
        compose.onNodeWithText("שינוי סדר").performClick()
        compose.onRoot().captureRoboImage("build/screens/favorites-ordering.png")
        compose.onNodeWithContentDescription("הזזה למעלה: סניף").performClick()
        compose.onNodeWithContentDescription("הזזה למטה: בית").performClick()
        compose.onNodeWithContentDescription("הזזה למעלה: בית").assertIsNotEnabled()
        compose.onNodeWithContentDescription("הזזה למטה: סניף").assertIsNotEnabled()
        assertEquals(listOf(4 to false, 1 to true), moves)
    }

    @Test fun placeEditingLarge() = show("place-edit-large", font = 2f) { PlaceScreen(saved[1].draft(), none, {}, {}, {}, {}, {}) }

    @Test fun searchBeforeTyping() {
        var cleared = 0
        show("search-recent") {
            SearchScreen("", SearchResults(), none, {}, {}, {}, {}, {}, {}, saved = saved,
                recent = listOf(RecentPlace("אלף 7", "דוגמה", 32.0, 34.8, 1)), onClearRecent = { cleared++ })
        }
        compose.onNodeWithText("מחיקת היעדים האחרונים").performClick()
        assertEquals(1, cleared)
    }

    private val plan5 get() = AlertPlan(trip().rides.map { it.toAlert(1) }, Duration.ofMinutes(3))

    @Test fun bells() {
        var plan by mutableStateOf<AlertPlan?>(null)
        val state = arrivals()
        val third = state.arrivals[3]
        show("stop-bells", dark = false) {
            CompositionLocalProvider(LocalAlerts provides AlertButtons(plan, { a, stop ->
                plan = AlertPlan(listOf(AlertRide(a.line, a.tripStart, AlertStop(stop, "אלף", 5001, a.time, here))))
            }, {})) { Stop(state.copy(arrivals = listOf(third.copy(tripStart = now.minusSeconds(60))) + state.arrivals)) }
        }
        compose.onAllNodesWithContentDescription("התראה לפני קו 5")[0].performClick()
        compose.onAllNodesWithContentDescription("ביטול ההתראה לפני קו 5").assertCountEquals(1)
        compose.onRoot().captureRoboImage("build/screens/stop-bells.png")
    }

    @Test fun bellsLargeText() = show("stop-bells-large", font = 2f) {
        CompositionLocalProvider(LocalAlerts provides AlertButtons(null, { _, _ -> }, {})) { Stop(arrivals()) }
    }

    @Test fun tripAlerts() {
        var toggled = 0
        var plan by mutableStateOf<AlertPlan?>(null)
        show("trip-alerts") {
            CompositionLocalProvider(LocalAlerts provides AlertButtons(plan, { _, _ -> }, { toggled++; plan = plan5 })) {
                TripScreen(trip(), "אלף 10", emptyMap(), true, null, none, {}, { _, _ -> }, {}, {}, trip().start)
            }
        }
        compose.onNodeWithText("לצאת עכשיו").assertIsDisplayed()
        compose.onNodeWithText("הפעלת התראות למסלול").performClick()
        compose.onNodeWithText("ביטול ההתראות").assertIsDisplayed()
        assertEquals(1, toggled)
    }

    @Test fun lastRide() {
        val last = Itinerary(trip().legs.map { if (it is Leg.Ride) it.copy(isLast = true) else it })
        show("route-last") { RouteScreen(RouteRequest(place), RouteState.Found(listOf(last), now), emptyMap(), false, none, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, now) }
        compose.onNodeWithText("נסיעה אחרונה להיום", substring = true).assertIsDisplayed()
    }

    @Test fun lastOfTheDay() {
        var request by mutableStateOf(RouteRequest(place))
        var left by mutableStateOf<java.time.Instant?>(null)
        show("route-last-mode") { Route(RouteState.Found(if (left == null) listOf(trip(300), trip(200)) else emptyList(), now, left), request, change = { request = it }) }
        compose.onNodeWithText("קו אחרון").performClick()
        assertEquals(RouteRequest(place, time = at("2027-01-06T04:00"), arriveBy = true, last = true), request)
        compose.onRoot().captureRoboImage("build/screens/route-last-mode.png")
        compose.onNodeWithText("האחרון ליום הזה", substring = true).assertExists()
        compose.onNodeWithText("רביעי").performClick()
        assertEquals("the night that ends Wednesday", at("2027-01-07T04:00"), request.time)
        left = at("2027-01-05T07:00")
        compose.onNodeWithText("כבר יצאה", substring = true).assertExists()
        compose.onNodeWithText("יציאה עכשיו").performClick()
        assertEquals(RouteRequest(place), request)
    }

    /** All lines side by side, the nearest first although the walk is longer, and the times of the first one that can be caught. */
    @Test fun routeShowsTheNearestOfEveryLine() {
        val first = trip().rides.first()
        fun line(id: Int, number: String) = first.line.copy(routeId = id, number = number, key = number)
        val direct = Itinerary(listOf(trip().legs[0], first.copy(routes = setOf(first.line.routeId, 771, 772), sameStops = setOf(771, 772)), trip().legs.last()))
        fun arrival(line: app.transitil.data.LineRef, minutes: Long, status: ArrivalStatus, delay: Int) =
            now.plusSeconds(minutes * 60).let { Arrival(line, it, status, it.minusSeconds(1200), delay) }
        val list = listOf(
            arrival(line(771, "13א"), 1, ArrivalStatus.LATE, 15), arrival(line(772, "14א"), 4, ArrivalStatus.LATE, 9),
            arrival(first.line, 7, ArrivalStatus.ON_TIME, -3), arrival(first.line, 33, ArrivalStatus.SCHEDULED, 0),
        )
        var opened: Itinerary? = null
        show("route-nearest") { Route(RouteState.Found(listOf(direct), now), arrivals = mapOf(100 to StopArrivals(100, list, LiveState.OK, now, now)), open = { opened = it }) }
        val left = listOf("13א", "14א", "5").map { compose.onNodeWithContentDescription("קו $it", useUnmergedTree = true).fetchSemanticsNode().positionInRoot.x }
        assertEquals("nearest first, from the right", left.sortedDescending(), left)
        listOf("1 דק׳", "4 דק׳", "7 דק׳").forEach { compose.onNodeWithText(it, useUnmergedTree = true).assertExists() }
        compose.onNodeWithText("33 דק׳", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("עולים על קו", substring = true).performClick()
        assertEquals("14א", opened!!.rides.single().line.number)
    }

    /** Two lines that fit, one of them with later times. */
    @Test fun tripWithSeveralLines() {
        val first = trip().rides.first()
        val other = first.line.copy(routeId = 777, number = "13", description = "כיוון אחר")
        val whole = Itinerary(trip().legs.map { if (it == first) first.copy(routes = setOf(first.line.routeId, 777)) else it })
        fun arrival(line: app.transitil.data.LineRef, minutes: Long, live: Boolean) =
            Arrival(line, now.plusSeconds(minutes * 60), if (live) ArrivalStatus.ON_TIME else ArrivalStatus.SCHEDULED, now.plusSeconds(minutes * 60 - 1200), if (live) 0 else null)
        val list = listOf(arrival(first.line, 3, true), arrival(other, 19, true), arrival(first.line, 23, true), arrival(first.line, 42, false), arrival(other, 38, false))
        show("trip-lines") { TripScreen(whole, "אלף 10", mapOf(100 to StopArrivals(100, list, LiveState.OK, now, now)), true, null, none, {}, { _, _ -> }, {}, {}, now) }
        compose.onNodeWithContentDescription("23 דק׳, זמן אמת · בזמן").assertExists()
        compose.onNodeWithContentDescription("38 דק׳, לפי לוח זמנים").assertExists()
        compose.onNodeWithText("כל הקווים שמתאימים", substring = true).assertExists()
    }

    @Test fun trains() {
        val stations = db.trainStations()
        val other = stations[0].copy(id = 9999, name = "תחנת דרום")
        var left = 0
        var searched = 0
        show("trains") {
            TrainsScreen(TrainsState(stations[0], false, other, stations + other), arrivals().copy(stopId = stations[0].id), listOf(other), here, none,
                emptyList(), {}, { left++ }, {}, {}, {}, { searched++ }, {}, {}, {})
        }
        compose.onNodeWithText("התחנה הקרובה אליך").assertIsDisplayed()
        compose.onNodeWithText("חיפוש רכבות").performClick()
        compose.onNodeWithText("יציאה").performClick()
        assertEquals(1 to 1, left to searched)
    }

    @Test fun stationPicker() {
        val stations = db.trainStations().let { it + it[0].copy(id = 9999, name = "עיר אחרת") }
        var chosen: Stop? = null
        show("station-pick") { StationPicker(app.transitil.R.string.station_to, stations, here, none, {}) { chosen = it } }
        compose.onNodeWithText("שם תחנת רכבת").performTextInput("אחר")
        compose.onNodeWithText(stations[0].name).assertDoesNotExist()
        compose.onNodeWithText("עיר אחרת").performClick()
        assertEquals(9999, chosen?.id)
    }

    @Test fun routeByTrain() {
        var left = 0
        show("route-trains") {
            RouteScreen(RouteRequest(place, place, trains = true), RouteState.Found(listOf(trip()), now), emptyMap(), false, none, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, now, onTrains = { left++ })
        }
        compose.onNodeWithText("יציאה").performClick()
        assertEquals(1, left)
        compose.onNodeWithText("תחנות ליד היעד").assertDoesNotExist()
    }

    @Test fun leaveTimePassed() {
        show("trip-passed") { TripScreen(trip(), "אלף 10", emptyMap(), true, null, none, {}, { _, _ -> }, {}, {}, trip().start.plusSeconds(300)) }
        compose.onNodeWithText("שעת היציאה עברה", substring = true).assertIsDisplayed()
    }

    @Test fun homeWithAlertAndShabbat() {
        var stopped = 0
        show("home-alert") {
            HomeScreen(TimetableState.Ready(db), NearbyState.Found(nearby), emptyMap(), false, false, none, {}, {}, {}, {}, {}, {}, {},
                LocalDate.of(2027, 1, 5), places = saved, alert = plan5, onStopAlert = { stopped++ }, restDay = RestDay.SHABBAT_EVE)
        }
        compose.onNodeWithText("ביטול ההתראות").performClick()
        assertEquals(1, stopped)
    }

    @Test fun alertSettings() {
        var settings by mutableStateOf(AlertSettings())
        show("about-alerts", dark = false) {
            AboutScreen(TimetableState.Ready(db), false, null, AppUpdateState.None, null, false, none, {}, {}, {}, {}, {}, settings, { settings = it })
        }
        compose.onNodeWithText("10 דק׳").performClick()
        compose.onNodeWithText("2 תחנות").performClick()
        assertEquals(AlertSettings(10, 2), settings)
    }

    @Test fun lineWithTheBusOnItsWay() {
        val line = db.line(10)!!
        val stops = line.directions[0].stops
        val board = stops.last().stop
        val vehicle = LiveVehicle("j", "1", line.ref!!.copy(routeId = 10), now, now.plusSeconds(400))
        val state = StopArrivals(board.id, listOf(Arrival(vehicle.line, vehicle.expected, ArrivalStatus.ON_TIME, now, 0, vehicle = vehicle)), LiveState.OK, now, now,
            mapOf("j" to stops[0].stop.point))
        show("line-bus") { LineScreen(LineState.Found(line), true, null, none, Boarding(setOf(board.id, board.parent ?: board.id), state), onBack = {}, onStop = {}, onAbout = {}) }
        compose.onNodeWithText("האוטובוס ליד ${stops[0].stop.name}. נשארו ${stops.size - 1} תחנות עד אליך").assertIsDisplayed()
        assertEquals(null, line.directions[0].stopNear(GeoPoint(33.0, 35.0), 2))
    }
}
