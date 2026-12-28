package app.transitil

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.transitil.ui.TrainsScreen
import app.transitil.ui.StationPicker
import app.transitil.data.Stop
import app.transitil.data.Mode
import app.transitil.alerts.AlertNotices
import app.transitil.data.Place
import app.transitil.data.PlaceIcon
import app.transitil.data.TimetableState
import app.transitil.data.restDay
import app.transitil.ui.AboutScreen
import app.transitil.ui.AlertButtons
import app.transitil.ui.AppViewModel
import app.transitil.ui.Boarding
import app.transitil.ui.FavoritesScreen
import app.transitil.ui.HomeScreen
import app.transitil.ui.LineScreen
import app.transitil.ui.LineState
import app.transitil.ui.LocalAlerts
import app.transitil.ui.LocalStars
import app.transitil.ui.MapScreen
import app.transitil.ui.MapTarget
import app.transitil.ui.PlaceDraft
import app.transitil.ui.PlaceScreen
import app.transitil.ui.RouteRequest
import app.transitil.ui.RouteScreen
import app.transitil.ui.RouteState
import app.transitil.ui.SearchScreen
import app.transitil.ui.Stars
import app.transitil.ui.TransitTheme
import app.transitil.ui.TripScreen
import app.transitil.ui.asPlace
import app.transitil.ui.draft
import app.transitil.ui.isFor
import app.transitil.ui.label
import java.time.Instant
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val services = (application as TransitApp).services
        setContent {
            TransitTheme {
                TransitRoot(viewModel(factory = viewModelFactory { initializer { AppViewModel(services) } }), ::open)
            }
        }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // Nothing on this phone can show the page.
        }
    }
}

private const val HOME = "home"
private const val MAP = "map"
private const val FAVORITES = "favorites"
private const val SEARCH = "search"
private const val ABOUT = "about"
private const val ROUTE = "route"
private const val TRIP = "trip"
private const val PLACE = "place"
private const val TRAINS = "trains"
private const val STATION = "station/{end}"
private const val PICK = "pick/{end}"

@Composable
fun TransitRoot(vm: AppViewModel, open: (Intent) -> Unit) {
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val dark = isSystemInDarkTheme()
    val timetable by vm.timetable.collectAsStateWithLifecycle()
    val updating by vm.updating.collectAsStateWithLifecycle()
    val appUpdate by vm.appUpdate.collectAsStateWithLifecycle()
    var denied by rememberSaveable { mutableStateOf(false) }
    val activity = androidx.activity.compose.LocalActivity.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        // After a second refusal Android no longer shows the dialog, so offer the settings page instead.
        denied = granted.isNotEmpty() && granted.values.none { it } &&
            activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) == false
        vm.refreshLocationSettings()
    }
    val askPermission = { permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
    val appSettings = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", BuildConfig.APPLICATION_ID, null))) }
    val locationSettings = { open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.refreshLocationSettings()
        vm.checkApp(false)
        vm.resumeAlerts()
    }

    fun showOnMap(target: MapTarget) {
        vm.mapTarget.value = target
        // Opening the tab would restore the screen that was open above the map, such as this same line or search.
        if (!nav.popBackStack(MAP, false)) nav.openTab(MAP, restore = false)
    }

    /** Trains are like an app of their own: no bar at the bottom, and a button to leave. */
    fun openTrains() = nav.navigate(TRAINS) { launchSingleTop = true }
    fun exitTrains() {
        vm.leaveTrains()
        if (!nav.popBackStack(TRAINS, true)) nav.popBackStack(HOME, false)
    }

    fun openStop(stop: Stop) {
        if (stop.mode != Mode.RAIL) return showOnMap(MapTarget.AtStop(stop.id))
        vm.trainFrom.value = stop
        if (!nav.popBackStack(TRAINS, false)) openTrains()
    }

    /** Starts empty, so that saved places and recent destinations are in view. Going back to a search keeps its text. */
    fun openSearch() {
        vm.setQuery("")
        nav.navigate(SEARCH)
    }

    fun routeTo(place: Place) {
        vm.setRoute(RouteRequest(place))
        nav.navigate(ROUTE) { launchSingleTop = true }
    }
    val pointName = stringResource(R.string.map_point)
    val places by vm.places.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val iconNames = PlaceIcon.entries.associateWith { stringResource(it.label()) }

    fun editPlace(draft: PlaceDraft) {
        vm.editing.value = draft
        nav.navigate(PLACE) { launchSingleTop = true }
    }
    fun newPlace(icon: PlaceIcon, address: Place? = null) =
        editPlace(PlaceDraft(0, if (icon == PlaceIcon.STAR) "" else iconNames.getValue(icon), icon, address))

    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val stars = favorites?.let { Stars(it.stopIds, it.lineKeys, vm::toggleStop, vm::toggleLine) }
    val snackbar = remember { SnackbarHostState() }
    val removed by vm.removed.collectAsStateWithLifecycle()
    val removedText = stringResource(R.string.favorite_removed)
    val undoText = stringResource(R.string.undo)
    LaunchedEffect(removed) {
        val item = removed ?: return@LaunchedEffect
        if (snackbar.showSnackbar(removedText, undoText, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) vm.putBack(item)
        vm.removed.value = null
    }

    val alert by vm.alert.collectAsStateWithLifecycle()
    val alertSettings by vm.alertSettings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val alertsBlocked = stringResource(R.string.alerts_blocked)
    val settingsText = stringResource(R.string.open_settings)
    val alertSet = stringResource(R.string.alert_set)
    var wanted by remember { mutableStateOf<Pair<Boolean, () -> Unit>?>(null) }
    fun startAlert(confirm: Boolean, start: () -> Unit) {
        val allowed = vm.alertsAllowed()
        if (allowed) start()
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            if (allowed) {
                if (confirm) snackbar.showSnackbar(alertSet)
            } else if (snackbar.showSnackbar(alertsBlocked, settingsText, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, BuildConfig.APPLICATION_ID))
            }
        }
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        wanted?.let { (confirm, start) -> startAlert(confirm, start) }
        wanted = null
    }
    /** Asks for the permission the first time an alert is wanted, and not before. */
    fun askThenStart(confirm: Boolean = true, start: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !vm.alertsAllowed()) {
            wanted = confirm to start
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else startAlert(confirm, start)
    }
    val bells = AlertButtons(
        alert,
        onArrival = { arrival, stop -> if (alert.isFor(arrival, stop)) vm.stopAlerts() else askThenStart { vm.alertFor(arrival, stop) } },
        onTrip = { trip -> if (alert.isFor(trip)) vm.stopAlerts() else askThenStart { vm.alertFor(trip) } },
    )

    CompositionLocalProvider(LocalStars provides stars, LocalAlerts provides bells) { Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (route == HOME || route == MAP || route == FAVORITES) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                listOf(
                    Triple(HOME, R.string.nav_home, R.drawable.ic_home), Triple(MAP, R.string.nav_map, R.drawable.ic_map),
                    Triple(FAVORITES, R.string.favorites, R.drawable.ic_star),
                ).forEach { (r, label, icon) ->
                    NavigationBarItem(route == r, { nav.openTab(r) }, { Icon(painterResource(icon), null) }, label = { Text(stringResource(label)) })
                }
                NavigationBarItem(false, ::openTrains, { Icon(painterResource(R.drawable.ic_train), null) }, label = { Text(stringResource(R.string.trains)) })
            }
        },
    ) { padding ->
        NavHost(nav, HOME) {
            composable(HOME) {
                val nearby by vm.nearby.collectAsStateWithLifecycle()
                val arrivals by vm.nearbyArrivals.collectAsStateWithLifecycle()
                HomeScreen(
                    timetable, nearby, arrivals, updating, denied, padding,
                    onSearch = ::openSearch, onAbout = { nav.navigate(ABOUT) },
                    onStop = { showOnMap(MapTarget.AtStop(it.id)) }, onAskPermission = askPermission,
                    onAppSettings = appSettings, onLocationSettings = locationSettings, onDownload = vm::updateTimetable,
                    appUpdate = appUpdate, onInstall = vm::installApp,
                    places = places, onPlace = ::routeTo, onNewPlace = { newPlace(it) },
                    alert = alert, onStopAlert = vm::stopAlerts, restDay = restDay(Instant.now()),
                )
            }
            composable(MAP) {
                val stops by vm.stopsGeoJson.collectAsStateWithLifecycle()
                val target by vm.mapTarget.collectAsStateWithLifecycle()
                val details by vm.stopDetails.collectAsStateWithLifecycle()
                val nearPlace by vm.stopsNearPlace.collectAsStateWithLifecycle()
                val me by vm.location.collectAsStateWithLifecycle()
                val nearby by vm.nearby.collectAsStateWithLifecycle()
                val arrivals by vm.stopArrivals.collectAsStateWithLifecycle()
                MapScreen(
                    dark, stops, target, details, arrivals, nearPlace, me, padding,
                    onSearch = ::openSearch,
                    onStop = { vm.mapTarget.value = MapTarget.AtStop(it) },
                    onLine = { line, stop -> nav.navigate("line/${line.routeId}?stop=${stop ?: -1}") },
                    onRefresh = vm::refreshArrivals,
                    onClosePanel = { vm.mapTarget.value = null },
                    onLocate = {
                        when (nearby) {
                            app.transitil.ui.NearbyState.NeedsPermission -> if (denied) appSettings() else askPermission()
                            app.transitil.ui.NearbyState.LocationOff -> locationSettings()
                            else -> Unit
                        }
                    },
                    onAbout = { nav.navigate(ABOUT) },
                    onRoute = ::routeTo,
                    onPoint = { vm.mapTarget.value = MapTarget.AtPlace(Place(pointName, "", it)) },
                )
            }
            composable(FAVORITES) {
                val arrivals by vm.favoriteArrivals.collectAsStateWithLifecycle()
                FavoritesScreen(
                    favorites?.withoutTrains(), arrivals, padding, onStop = ::openStop,
                    onLine = { nav.navigate("line/${it.routeId}") }, onSearch = ::openSearch,
                    places = places, onPlace = ::routeTo, onEditPlace = { editPlace(it.draft()) },
                    onNewPlace = { newPlace(if (places.none { it.icon == PlaceIcon.HOME }) PlaceIcon.HOME else PlaceIcon.STAR) },
                )
            }
            composable(TRAINS) {
                val state by vm.trains.collectAsStateWithLifecycle()
                val arrivals by vm.trainArrivals.collectAsStateWithLifecycle()
                BackHandler(onBack = ::exitTrains)
                val me by vm.location.collectAsStateWithLifecycle()
                TrainsScreen(
                    state, arrivals, favorites?.stations.orEmpty(), me, padding, favorites?.trains.orEmpty(), { nav.navigate("line/${it.routeId}") }, onExit = ::exitTrains,
                    onPickFrom = { nav.navigate("station/from") }, onPickTo = { nav.navigate("station/to") },
                    onSwap = { state.origin.let { from -> vm.trainFrom.value = state.destination; vm.trainTo.value = from } },
                    onSearch = { if (vm.searchTrains()) nav.navigate(ROUTE) },
                    onStation = { vm.trainFrom.value = it },
                    onTrain = { nav.navigate("line/${it.line.routeId}?stop=${state.origin?.id ?: -1}") }, onRefresh = vm::refreshArrivals,
                )
            }
            composable(STATION) { entry ->
                val from = entry.arguments?.getString("end") == "from"
                val state by vm.trains.collectAsStateWithLifecycle()
                val me by vm.location.collectAsStateWithLifecycle()
                StationPicker(if (from) R.string.station_from else R.string.station_to, state.stations, me, padding, { nav.popBackStack() }) { stop ->
                    (if (from) vm.trainFrom else vm.trainTo).value = stop
                    // Opened from the results, the choice changes them at once.
                    if (nav.previousBackStackEntry?.destination?.route == ROUTE) vm.routeRequest.value?.let {
                        vm.setRoute(if (from) it.copy(from = stop.asPlace()) else it.copy(to = stop.asPlace()))
                    }
                    nav.popBackStack()
                }
            }
            composable(PLACE) {
                val draft by vm.editing.collectAsStateWithLifecycle()
                LaunchedEffect(draft) { if (draft == null) nav.popBackStack(HOME, false) }
                PlaceScreen(
                    draft ?: return@composable, padding, onChange = { vm.editing.value = it },
                    onAddress = { vm.setQuery(""); nav.navigate("pick/place") }, onBack = { nav.popBackStack() },
                    onSave = { vm.savePlace(); nav.popBackStack() },
                    onDelete = { places.firstOrNull { it.id == draft?.id }?.let(vm::removePlace); nav.popBackStack() },
                )
            }
            composable(ROUTE) {
                val request by vm.routeRequest.collectAsStateWithLifecycle()
                val state by vm.routeState.collectAsStateWithLifecycle()
                val arrivals by vm.rideArrivals.collectAsStateWithLifecycle()
                LaunchedEffect(state) { vm.watchRides((state as? RouteState.Found)?.trips.orEmpty().mapNotNull { it.rides.firstOrNull() }, false) }
                // After Android closed the app in the background there is no request to show.
                LaunchedEffect(request) { if (request == null) nav.popBackStack(HOME, false) }
                RouteScreen(
                    request ?: return@composable, state, arrivals, denied, padding,
                    onBack = { nav.popBackStack() }, onChange = vm::setRoute,
                    onPickFrom = { if (request?.trains == true) nav.navigate("station/from") else { vm.setQuery(""); nav.navigate("pick/from") } },
                    onPickTo = { if (request?.trains == true) nav.navigate("station/to") else { vm.setQuery(""); nav.navigate("pick/to") } },
                    onTrains = {
                        request?.let {
                            if (it.trains) exitTrains()
                            else {
                                vm.trainsFor(it)
                                openTrains()
                            }
                        }
                    },
                    onTrip = { vm.trip.value = it; nav.navigate(TRIP) }, onRetry = vm::plan,
                    onAskPermission = askPermission, onAppSettings = appSettings, onLocationSettings = locationSettings,
                    onStopsNear = { request?.let { showOnMap(MapTarget.AtPlace(it.to)) } }, onAbout = { nav.navigate(ABOUT) },
                    onSavePlace = request?.takeIf { !it.trains }?.to?.takeIf { to -> places.none { it.lat == to.point.lat && it.lon == to.point.lon } }
                        ?.let { to -> { newPlace(if (places.none { it.icon == PlaceIcon.HOME }) PlaceIcon.HOME else PlaceIcon.STAR, to) } },
                )
            }
            composable(TRIP) {
                val trip by vm.trip.collectAsStateWithLifecycle()
                val request by vm.routeRequest.collectAsStateWithLifecycle()
                val arrivals by vm.rideArrivals.collectAsStateWithLifecycle()
                val me by vm.location.collectAsStateWithLifecycle()
                LaunchedEffect(trip) { if (trip == null) nav.popBackStack(HOME, false) else vm.watchRides(trip!!.rides, true) }
                TripScreen(
                    trip ?: return@composable, request?.to?.name ?: stringResource(R.string.destination), arrivals, dark, me, padding,
                    onBack = { nav.popBackStack() }, onLine = { line, stop -> nav.navigate("line/${line.routeId}?stop=${stop ?: -1}") },
                    onRefresh = vm::refreshArrivals, onAbout = { nav.navigate(ABOUT) },
                    onExitTrains = if (request?.trains == true) ::exitTrains else null,
                )
            }
            composable(PICK) { entry ->
                val end = entry.arguments?.getString("end")
                val origin = end == "from"
                val query by vm.queryText.collectAsStateWithLifecycle()
                val results by vm.results.collectAsStateWithLifecycle()
                vm.location.collectAsStateWithLifecycle()
                fun choose(place: Place?) {
                    if (end == "place") vm.editing.value = vm.editing.value?.copy(address = place)
                    else vm.routeRequest.value?.let { vm.setRoute(if (origin) it.copy(from = place) else it.copy(to = place ?: it.to)) }
                    nav.popBackStack()
                }
                CompositionLocalProvider(LocalStars provides null) {
                    SearchScreen(
                        query, results, padding, vm::setQuery, onBack = { nav.popBackStack() }, onLine = {},
                        onStop = { choose(it.asPlace()) }, onPlace = { choose(it) }, onRetry = vm::retryPlaces,
                        picking = true, onMyLocation = if (origin) ({ choose(null) }) else null,
                        saved = if (end == "place") emptyList() else places, recent = recent, onClearRecent = { vm.clearRecent() },
                    )
                }
            }
            composable(SEARCH) {
                val query by vm.queryText.collectAsStateWithLifecycle()
                val results by vm.results.collectAsStateWithLifecycle()
                // Keeps the position fresh while searching, so that near results come first.
                vm.location.collectAsStateWithLifecycle()
                SearchScreen(
                    query, results, padding, vm::setQuery, onBack = { nav.popBackStack() },
                    onLine = { nav.navigate("line/${it.routeId}") },
                    onStop = { showOnMap(MapTarget.AtStop(it.id)) },
                    onPlace = ::routeTo,
                    onRetry = vm::retryPlaces, saved = places, recent = recent, onClearRecent = { vm.clearRecent() },
                )
            }
            composable("line/{route}?stop={stop}", listOf(
                navArgument("route") { type = NavType.IntType },
                navArgument("stop") { type = NavType.IntType; defaultValue = -1 },
            )) { entry ->
                val id = entry.arguments?.getInt("route") ?: 0
                val chosen = entry.arguments?.getInt("stop")?.takeIf { it >= 0 }
                val state by produceState<LineState>(LineState.Loading, id, timetable) {
                    value = when (timetable) {
                        TimetableState.Loading -> LineState.Loading
                        TimetableState.Missing -> LineState.Missing
                        is TimetableState.Ready -> vm.line(id)?.let { LineState.Found(it) } ?: LineState.Missing
                    }
                }
                val me by vm.location.collectAsStateWithLifecycle()
                val arrivals by vm.lineArrivals.collectAsStateWithLifecycle()
                LaunchedEffect(chosen) { vm.setLineStop(chosen, id) }
                LineScreen(
                    state, dark, me, padding,
                    Boarding(setOfNotNull(chosen), arrivals?.takeIf { it.stopId == chosen }), vm::lineTimes,
                    onBack = { nav.popBackStack() }, onStop = ::openStop,
                    onAbout = { nav.navigate(ABOUT) }, onRefresh = vm::refreshArrivals,
                )
            }
            composable(ABOUT) {
                val result by vm.updateResult.collectAsStateWithLifecycle()
                val appCheck by vm.appCheck.collectAsStateWithLifecycle()
                val appChecking by vm.appChecking.collectAsStateWithLifecycle()
                AboutScreen(
                    timetable, updating, result, appUpdate, appCheck, appChecking, padding, { nav.popBackStack() }, vm::updateTimetable,
                    onCheckApp = { vm.checkApp(true) }, onInstall = vm::installApp,
                    onLink = { open(Intent(Intent.ACTION_VIEW, it.toUri())) },
                    alerts = alertSettings, onAlerts = vm::changeAlerts, onTryAlert = { askThenStart(false, vm::tryAlert) },
                    onAlertSound = {
                        vm.alertsAllowed() // Makes sure that the page below exists.
                        open(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, BuildConfig.APPLICATION_ID)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, AlertNotices.ALERTS))
                    },
                )
            }
        }
    } }
}

private fun NavHostController.openTab(route: String, restore: Boolean = true) {
    // Home is always at the bottom. Navigating to it would restore whatever was last open above it, such as an old search.
    if (route == HOME) popBackStack(HOME, inclusive = false, saveState = true)
    else navigate(route) {
        popUpTo(HOME) { saveState = true }
        launchSingleTop = true
        restoreState = restore
    }
}
