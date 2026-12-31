package app.transitil.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.transitil.Services
import app.transitil.alerts.AlertPlan
import app.transitil.alerts.AlertRide
import app.transitil.alerts.AlertSettings
import app.transitil.alerts.AlertStop
import app.transitil.data.AppCheck
import app.transitil.data.AppUpdateState
import app.transitil.data.Arrival
import app.transitil.data.ArrivalsWatcher
import app.transitil.data.GeoPoint
import app.transitil.data.Itinerary
import app.transitil.data.Leg
import app.transitil.data.Line
import app.transitil.data.LineDirection
import app.transitil.data.LineLive
import app.transitil.data.LineRef
import app.transitil.data.LineWatcher
import app.transitil.data.Mode
import app.transitil.data.Place
import app.transitil.data.PlaceIcon
import app.transitil.data.RecentPlace
import app.transitil.data.RideStop
import app.transitil.data.SavedLine
import app.transitil.data.SavedPlace
import app.transitil.data.SavedStop
import app.transitil.data.SearchText
import app.transitil.data.Stop
import app.transitil.data.StopArrivals
import app.transitil.data.Street
import app.transitil.data.StreetMatches
import app.transitil.data.StreetSearch
import app.transitil.data.TimetableDb
import app.transitil.data.TimetableState
import app.transitil.data.UpdateResult
import app.transitil.data.arrangeItineraries
import app.transitil.data.lastItineraries
import app.transitil.data.nextMorning
import app.transitil.location.Position
import app.transitil.location.current
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class NearbyStop(val stop: Stop, val meters: Int, val lines: List<LineRef>)

sealed interface NearbyState {
    data object NeedsPermission : NearbyState
    data object LocationOff : NearbyState
    data object Locating : NearbyState
    data class Found(val stops: List<NearbyStop>) : NearbyState
}

/** Added to the city of a house that is not on the map. */
const val ESTIMATED = " · מיקום משוער, באמצע הרחוב"

/** As many as fit on the screen without "more". */
private const val WITH_STREET = 8

enum class PlacesStatus { IDLE, LOADING, DONE, UNAVAILABLE }

data class SearchResults(
    val query: String = "",
    val lines: List<LineRef> = emptyList(),
    val stops: List<Stop> = emptyList(),
    val places: List<Place> = emptyList(),
    val placesStatus: PlacesStatus = PlacesStatus.IDLE,
    /** The house number in the query, when its street was found. */
    val house: String? = null,
    /** Streets were found on the phone. Decides the order once, so that slower answers do not push rows away under the finger. */
    val addressesFirst: Boolean = false,
) {
    val isEmpty get() = lines.isEmpty() && stops.isEmpty() && places.isEmpty() && placesStatus == PlacesStatus.DONE
}

/** [from] is null for the current location, and [time] is null for now. */
data class RouteRequest(val to: Place, val from: Place? = null, val time: Instant? = null, val arriveBy: Boolean = false,
    /** Look for the last way to go. Then [time] is four in the morning, when the day ends. */
    val last: Boolean = false,
    /** Between two railway stations, by train only. */
    val trains: Boolean = false,
)

sealed interface RouteState {
    data object NeedsPermission : RouteState
    data object LocationOff : RouteState
    data object Locating : RouteState
    data object Loading : RouteState
    data object Unavailable : RouteState
    data class Found(val trips: List<Itinerary>, val askedAt: Instant, /** When the last trip left, if that is why there is none. */ val lastLeft: Instant? = null) : RouteState
}

fun Stop.asPlace() = Place(name, city, point)

/** The stop that is open, or the place whose stops are listed. */
sealed interface Shown {
    data class AtStop(val stopId: Int) : Shown
    data class AtPlace(val place: Place) : Shown
}

/** [members] are the platforms when the stop is a station. */
data class StopDetails(val stop: Stop, val lines: List<LineRef>, val members: Set<Int> = emptySet())

fun Leg.Ride.toAlert(stopsBefore: Int): AlertRide {
    fun RideStop.alert() = AlertStop(id, name, code.toIntOrNull(), time, point)
    return AlertRide(line, tripStart, from.alert(), to.alert(), stops[(stops.lastIndex - stopsBefore).coerceAtLeast(0)].alert())
}

/** A saved place while it is being edited. [id] is 0 for a new one. */
data class PlaceDraft(val id: Int, val name: String, val icon: PlaceIcon, val address: Place?) {
    val complete get() = name.isNotBlank() && address != null
}
fun SavedPlace.draft() = PlaceDraft(id, name, icon, Place(address, area, GeoPoint(lat, lon)))

/** [details] is null when the stop is not in the timetable. */
data class FavoriteStop(val saved: SavedStop, val details: StopDetails?)
data class FavoriteLine(val saved: SavedLine, val line: LineRef?)

/** [matched] is false while there is no timetable to look in, when nothing can be said about what is missing. */
data class FavoritesState(val stops: List<FavoriteStop>, val lines: List<FavoriteLine>, val matched: Boolean) {
    val stopIds = stops.flatMapTo(HashSet()) { listOfNotNull(it.saved.id, it.details?.stop?.id) }
    val lineKeys = lines.mapTo(HashSet()) { it.saved.key }
    /** Saved stations and trains are on the screen of the trains. */
    val stations get() = stops.mapNotNull { it.details?.stop }.filter { it.mode == Mode.RAIL }
    val trains get() = lines.mapNotNull { it.line }.filter { it.mode == Mode.RAIL }
    fun withoutTrains() = copy(stops = stops.filter { it.details?.stop?.mode != Mode.RAIL }, lines = lines.filter { it.line?.mode != Mode.RAIL })
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class AppViewModel(private val services: Services) : ViewModel() {
    val timetable: StateFlow<TimetableState> = services.timetable.state

    private val locationSettings = MutableStateFlow(readLocationSettings())
    private fun readLocationSettings() = services.location.hasPermission() to services.location.isEnabled()

    /** Called when the app returns to the front or a permission dialog closes. */
    fun refreshLocationSettings() { locationSettings.value = readLocationSettings() }

    /** Forgotten as soon as nothing follows it. Otherwise the app would open with the place where it was last closed. */
    private val position: StateFlow<Position?> = locationSettings
        .flatMapLatest { (allowed, on) -> if (allowed && on) services.location.updates() else flowOf<Position?>(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000, 0), null)

    val location: StateFlow<GeoPoint?> = position.map { it?.point }
        .distinctUntilChanged { a, b -> a != null && b != null && a.metersTo(b) < 10 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), null)

    val nearby: StateFlow<NearbyState> = combine(
        locationSettings, location.distinctUntilChanged { a, b -> a != null && b != null && a.metersTo(b) < 25 }, timetable,
    ) { settings, point, state -> Triple(settings, point, state) }
        .mapLatest { (settings, point, state) ->
            when {
                !settings.first -> NearbyState.NeedsPermission
                !settings.second -> NearbyState.LocationOff
                point == null || state !is TimetableState.Ready -> NearbyState.Locating
                else -> NearbyState.Found(state.db.nearbyWithLines(point, 6))
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), NearbyState.Locating)

    private fun TimetableDb.nearbyWithLines(point: GeoPoint, limit: Int) =
        nearby(point, limit).map { NearbyStop(it, it.point.metersTo(point).toInt(), linesAt(it.id)) }

    init {
        viewModelScope.launch(Dispatchers.IO) { timetable.collect { (it as? TimetableState.Ready)?.db?.warmUp() } }
    }

    private val query = MutableStateFlow("")
    private val retry = MutableStateFlow(0)
    val queryText: StateFlow<String> = query
    fun setQuery(text: String) { query.value = text }
    fun retryPlaces() { retry.value++ }

    @Volatile private var answered: List<Place> = emptyList()
    private fun Place.fits(query: String): Boolean {
        val own = SearchText.tokens("$name $area")
        return SearchText.tokens(query).all { word -> own.any { it.startsWith(word) } }
    }

    val results: StateFlow<SearchResults> = combine(query, retry, timetable) { q, _, state -> q.trim() to state }
        .flatMapLatest { (q, state) ->
            flow {
                if (q.isEmpty()) {
                    emit(SearchResults())
                    return@flow
                }
                delay(40)
                val near = location.value
                val db = (state as? TimetableState.Ready)?.db
                val hasLetters = q.any { it.isLetter() }
                val found = if (hasLetters) services.streets.search(q, near, 40) else StreetMatches(emptyList(), null)
                // Another letter may have come meanwhile, and then this answer is of no use.
                currentCoroutineContext().ensureActive()
                val asksService = q.length >= 3 && hasLetters
                // Places from the answer before this letter stay in view while they still fit.
                val kept = if (found.house != null) emptyList() else StreetSearch.others(found.streets, answered.filter { it.fits(q) })
                val local = SearchResults(
                    query = q,
                    lines = db?.searchLines(q, near, 12).orEmpty(),
                    stops = db?.searchStops(q, near, 100).orEmpty(),
                    places = found.streets.map { it.asPlace(found.house) } + kept,
                    addressesFirst = found.streets.isNotEmpty(),
                    house = found.house,
                    placesStatus = if (asksService) PlacesStatus.LOADING else PlacesStatus.DONE,
                )
                emit(local)
                if (!asksService) return@flow
                // Ask the outside service only once typing pauses.
                delay(300)
                val whole = try {
                    local.copy(places = withService(q, near, found), placesStatus = PlacesStatus.DONE)
                } catch (e: IOException) {
                    return@flow emit(local.copy(placesStatus = PlacesStatus.UNAVAILABLE))
                }
                emit(whole)
                if (whole.places.take(WITH_STREET).none { it.noStreet }) return@flow
                // Streets of places take a request each, so only for an answer that stays on screen.
                delay(400)
                val places = withStreets(whole.places)
                answered = answered.map { old -> places.firstOrNull { it.name == old.name && it.point == old.point } ?: old }
                emit(whole.copy(places = places))
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), SearchResults())

    /** A place whose street cannot be found out keeps only its city. */
    private suspend fun withStreets(places: List<Place>): List<Place> = coroutineScope {
        places.mapIndexed { i, place ->
            async { if (i < WITH_STREET) try { services.places.withStreet(place) } catch (e: IOException) { place } else place }
        }.awaitAll()
    }

    /** The streets on the phone, with what only the service knows: house numbers, and places that are not streets. */
    private suspend fun withService(query: String, near: GeoPoint?, found: StreetMatches): List<Place> {
        val house = found.house
        if (house == null || found.streets.isEmpty()) {
            // Streets found for the last answer stay, so that they do not blink with every letter.
            val before = answered.filter { !it.noStreet }
            answered = services.places.search(query, near).map { new -> before.firstOrNull { new.noStreet && it.name == new.name && it.point == new.point } ?: new }
            return found.streets.map { it.asPlace(null) } + StreetSearch.others(found.streets, answered)
        }
        val exact = coroutineScope {
            found.streets.take(3).map { street ->
                async { StreetSearch.exactHouse(street, house, services.places.search("${street.name} $house ${street.city}", street.point)) }
            }.awaitAll()
        }
        // Houses that are on the map go first.
        return exact.filterNotNull() + found.streets.filterIndexed { i, _ -> exact.getOrNull(i) == null }.map { it.asPlace(house) }
    }

    /** With a house number the point is only an estimate, and [Place.area] says so wherever the place is kept. */
    private fun Street.asPlace(house: String?) =
        if (house == null) Place(name, city, point) else Place("$name $house", "$city$ESTIMATED", point)

    val shown = MutableStateFlow<Shown?>(null)

    val stopDetails: StateFlow<StopDetails?> = combine(shown, timetable) { target, state ->
        val db = (state as? TimetableState.Ready)?.db
        if (target is Shown.AtStop && db != null) db.station(target.stopId)?.let { StopDetails(it, db.linesAt(it.id), db.platforms(it.id)) } else null
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    val stopsNearPlace: StateFlow<List<NearbyStop>?> = combine(shown, timetable) { target, state ->
        val db = (state as? TimetableState.Ready)?.db
        if (target is Shown.AtPlace && db != null) db.nearbyWithLines(target.place.point, 6) else null
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    private val watcher = ArrivalsWatcher(services.realtime)
    private val refreshes = MutableSharedFlow<Unit>()
    fun refreshArrivals() { viewModelScope.launch { refreshes.emit(Unit) } }

    /** Live and planned arrivals at a stop, for as long as the result is collected. */
    private fun arrivalsAt(stopId: Int, watchRoutes: Boolean, onlyRoute: Int? = null): Flow<StopArrivals?> = timetable.flatMapLatest { state ->
        val db = (state as? TimetableState.Ready)?.db
        val stop = db?.station(stopId)
        if (stop == null) flowOf<StopArrivals?>(null) else watcher.watch(db, stop, refreshes, watchRoutes, onlyRoute?.let { db.line(it)?.ref?.key })
    }.flowOn(Dispatchers.IO)

    val stopArrivals: StateFlow<StopArrivals?> = shown
        .flatMapLatest { if (it is Shown.AtStop) arrivalsAt(it.stopId, true) else flowOf<StopArrivals?>(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    /** Arrivals at the three nearest stops. More would come close to the limit of the live source. */
    val nearbyArrivals: StateFlow<Map<Int, StopArrivals>> = nearby
        // What is known stays while the location is looked for again.
        .filter { it != NearbyState.Locating }
        .map { state -> (state as? NearbyState.Found)?.stops.orEmpty().take(3).map { it.stop.id } }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) flowOf(emptyMap())
            else combine(ids.map { arrivalsAt(it, false) }) { list -> list.filterNotNull().associateBy { it.stopId } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), emptyMap())

    /** Trains are not followed. The live source does not say where they are. */
    fun followLine(direction: LineDirection, board: Int?): Flow<LineLive> =
        if (direction.stops.any { it.stop.mode == Mode.RAIL }) flowOf(LineLive.Off)
        else LineWatcher(services.realtime).follow(direction, board, location, refreshes).flowOn(Dispatchers.IO)

    /** The stop where the user boards the line that is open. */
    private val lineStop = MutableStateFlow<Pair<Int, Int>?>(null)
    fun setLineStop(id: Int?, routeId: Int) { lineStop.value = id?.let { it to routeId } }
    val lineArrivals: StateFlow<StopArrivals?> = lineStop
        .flatMapLatest { at -> if (at == null) flowOf<StopArrivals?>(null) else at.let { (id, routeId) -> arrivalsAt(id, true, routeId).map { it?.copy(stopId = id) } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    suspend fun lineTimes(date: LocalDate, stopId: Int, routes: Set<Int>): List<Instant> = withContext(Dispatchers.IO) {
        (timetable.value as? TimetableState.Ready)?.db?.timesOn(date, stopId, routes).orEmpty()
    }

    // Route planning

    val routeRequest = MutableStateFlow<RouteRequest?>(null)
    val routeState = MutableStateFlow<RouteState>(RouteState.Loading)
    val trip = MutableStateFlow<Itinerary?>(null)
    private var planning: Job? = null

    fun setRoute(request: RouteRequest) {
        if (request.trains) {
            trainFrom.value = stationAt(request.from)
            trainTo.value = stationAt(request.to)
            routeRequest.value?.takeIf { !it.trains }?.let { beforeTrains = it }
        } else if (request.to != routeRequest.value?.to) remember(request.to)
        routeRequest.value = request
        plan()
    }

    /** Saved places have their own button, and a point on the map has no name to recognise it by. */
    private fun remember(to: Place) {
        if (to.area.isEmpty() || places.value.any { it.asPlace().run { name == to.name && point == to.point } }) return
        viewModelScope.launch(Dispatchers.IO) {
            services.favorites.add(RecentPlace(to.name, to.area, to.point.lat, to.point.lon, System.currentTimeMillis()))
            services.favorites.trimRecent()
        }
    }

    /** Asks once. The answer stays until the user asks for something else or comes back to the app, so the list does not move under their finger. */
    fun plan() {
        val request = routeRequest.value ?: return
        planning?.cancel()
        plannedAt = Instant.now()
        planning = viewModelScope.launch {
            routeState.value = RouteState.Loading
            val from = request.from?.point ?: here()
            routeState.value = RouteState.Loading
            val asked = Instant.now()
            val time = request.time ?: asked
            routeState.value = try {
                val all = if (request.trains) {
                    services.routes.planTrains(stationAt(request.from)?.id ?: throw IOException("no station"), stationAt(request.to)?.id ?: throw IOException("no station"), time, request.arriveBy)
                } else services.routes.plan(from, request.to.point, time, request.arriveBy)
                if (request.last) {
                    val best = lastItineraries(all, asked.minusSeconds(60))
                    val left = if (best.isEmpty()) all.filter { it.rides.isNotEmpty() }.maxOfOrNull { it.start } else null
                    // A trip of the night before says nothing about this day.
                    RouteState.Found(withOtherLines(best), asked, left?.takeIf { nextMorning(it) == time })
                } else {
                    val best = arrangeItineraries(all, request.arriveBy, maxOf(asked, if (request.arriveBy) asked else time).minusSeconds(60))
                    RouteState.Found(withOtherLines(best), asked)
                }
            } catch (e: IOException) {
                RouteState.Unavailable
            }
        }
    }

    private suspend fun here(): GeoPoint {
        refreshLocationSettings()
        return locationSettings.mapLatest { (allowed, on) ->
            routeState.value = when {
                !allowed -> RouteState.NeedsPermission
                !on -> RouteState.LocationOff
                else -> RouteState.Locating
            }
            if (allowed && on) position.filterNotNull().current() else null
        }.filterNotNull().first().point
    }

    private var plannedAt = Instant.MIN
    private var leftAt = Instant.MIN
    /** The user went to another app or locked the phone. */
    fun left(now: Instant = Instant.now()) { leftAt = now }

    /** Back in the app, a route from here or for now is looked for again. After a quick look elsewhere it stays as it was. */
    fun routeShown(now: Instant = Instant.now()) {
        val request = routeRequest.value ?: return
        if ((request.from == null || request.time == null) && plannedAt < leftAt && plannedAt < now.minusSeconds(30)) plan()
    }

    private suspend fun withOtherLines(found: List<Itinerary>): List<Itinerary> = withContext(Dispatchers.IO) {
        val db = (timetable.value as? TimetableState.Ready)?.db ?: return@withContext found
        found.map { trip ->
            Itinerary(trip.legs.map { leg ->
                val from = (leg as? Leg.Ride)?.from?.id
                val line = from?.let { db.line(leg.line.routeId)?.ref }
                if (leg !is Leg.Ride || from == null) leg
                else if (leg.line.mode == Mode.RAIL || leg.to.id == null) leg.copy(isLast = line != null && db.isLast(from, line, leg.start))
                else leg.copy(isLast = line != null && db.isLast(from, line, leg.start), also = db.linesBetween(leg.from.id!!, leg.to.id!!, leg.start.minusSeconds(300), leg.start.plusSeconds(1200))
                    .filter { it.number != leg.line.number }.distinctBy { it.number to it.agency }.take(3),
                    routes = db.linesBetween(leg.from.id!!, leg.to.id!!, leg.start.minusSeconds(3600), leg.start.plusSeconds(3 * 3600)).mapTo(hashSetOf(leg.line.routeId)) { it.routeId },
                    sameStops = leg.stops.mapNotNull { it.id }.takeIf { it.size == leg.stops.size }?.let(db::routesThrough).orEmpty())
            })
        }
    }

    // Trains

    private val stations: StateFlow<List<Stop>> = timetable.map { (it as? TimetableState.Ready)?.db?.trainStations().orEmpty() }
        .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val trainFrom = MutableStateFlow<Stop?>(null)
    val trainTo = MutableStateFlow<Stop?>(null)
    private fun stationAt(place: Place?) = stations.value.firstOrNull { it.point == place?.point }
    private fun nearestStation(point: GeoPoint?) = point?.let { p -> stations.value.minByOrNull { it.point.metersTo(p) } }

    val trains: StateFlow<TrainsState> = combine(trainFrom, trainTo, stations, location) { from, to, all, me ->
        TrainsState(from ?: me?.let { p -> all.minByOrNull { it.point.metersTo(p) } }, from != null, to, all)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), TrainsState())

    val trainArrivals: StateFlow<StopArrivals?> = trains.map { it.origin?.id }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf<StopArrivals?>(null) else arrivalsAt(id, false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    /** Starts from the stations around the ends of a route that was looked for without trains. */
    fun trainsFor(request: RouteRequest) {
        trainFrom.value = nearestStation(request.from?.point)
        trainTo.value = nearestStation(request.to.point)
    }

    /** The route that was open before the trains. */
    private var beforeTrains: RouteRequest? = null
    fun leaveTrains() {
        if (routeRequest.value?.trains == true) beforeTrains?.let(::setRoute)
        beforeTrains = null
    }

    /** False when a station is still missing. */
    fun searchTrains(): Boolean {
        val state = trains.value
        val from = state.origin ?: return false
        val to = state.destination?.takeIf { it.id != from.id } ?: return false
        setRoute(RouteRequest(to.asPlace(), from.asPlace(), trains = true))
        return true
    }

    // Alerts

    val alert: StateFlow<AlertPlan?> = services.alerts.active
    val alertSettings: StateFlow<AlertSettings> = services.alerts.settings
    fun changeAlerts(settings: AlertSettings) = services.alerts.change(settings)
    fun alertsAllowed() = services.alerts.allowed()
    fun stopAlerts() = services.alerts.stop()
    fun resumeAlerts() = services.alerts.resume()
    fun tryAlert() = services.alerts.tryOut()

    fun alertFor(arrival: Arrival, stopId: Int) {
        val stop = (timetable.value as? TimetableState.Ready)?.db?.stop(stopId) ?: return
        val planned = arrival.time.minusSeconds(60L * (arrival.delayMinutes ?: 0))
        val ride = AlertRide(arrival.line, arrival.tripStart, AlertStop(stop.id, stop.name, stop.code, planned, stop.point))
        services.alerts.start(AlertPlan(listOf(ride), lead = lead()))
    }

    fun alertFor(trip: Itinerary) {
        val rides = trip.rides.ifEmpty { return }.map { it.toAlert(alertSettings.value.stopsBefore) }
        services.alerts.start(AlertPlan(rides, Duration.between(trip.start, trip.rides.first().start), lead()))
    }
    private fun lead() = Duration.ofMinutes(alertSettings.value.leadMinutes.toLong())

    /** Stops where the rides on screen begin. Their arrivals tell whether those rides are on time. */
    private val rideStops = MutableStateFlow(emptyList<Int>() to false)
    fun watchRides(rides: List<Leg.Ride>, watchRoutes: Boolean) {
        val soon = Instant.now().plusSeconds(90 * 60)
        rideStops.value = rides.filter { it.start < soon }.mapNotNull { it.from.id }.distinct().take(3) to watchRoutes
    }
    val rideArrivals: StateFlow<Map<Int, StopArrivals>> = rideStops
        .flatMapLatest { (ids, watchRoutes) ->
            if (ids.isEmpty()) flowOf(emptyMap())
            else combine(ids.map { arrivalsAt(it, watchRoutes) }) { list ->
                ids.zip(list).mapNotNull { (id, a) -> a?.let { id to it } }.toMap()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), emptyMap())

    // Favourites. They come back from the phone's storage at every start, and are matched to the timetable of the day.

    val favorites: StateFlow<FavoritesState?> = combine(services.favorites.stops(), services.favorites.lines(), timetable) { stops, lines, state ->
        val db = (state as? TimetableState.Ready)?.db
        FavoritesState(
            stops.map { s -> FavoriteStop(s, db?.savedStop(s.id, s.code)?.let { StopDetails(it, db.linesAt(it.id)) }) },
            lines.map { l -> FavoriteLine(l, db?.lineByKey(l.key)) },
            matched = db != null,
        )
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The last favourite that was removed, until it is put back or forgotten. */
    val removed = MutableStateFlow<Any?>(null)

    fun toggleStop(stop: Stop) = viewModelScope.launch(Dispatchers.IO) {
        val id = stop.parent ?: stop.id
        val saved = favorites.value?.stops?.firstOrNull { it.saved.id == id || it.details?.stop?.id == id }?.saved
        if (saved != null) {
            services.favorites.removeStop(saved.id)
            removed.value = saved
        } else {
            // A platform is saved as its station, because that is what opens.
            val whole = (timetable.value as? TimetableState.Ready)?.db?.station(stop.id) ?: stop
            services.favorites.add(SavedStop(whole.id, whole.code, whole.name, whole.city, System.currentTimeMillis()))
        }
    }

    fun toggleLine(line: LineRef) = viewModelScope.launch(Dispatchers.IO) {
        val saved = favorites.value?.lines?.firstOrNull { it.saved.key == line.key }?.saved
        if (saved != null) {
            services.favorites.removeLine(saved.key)
            removed.value = saved
        } else {
            // In a stop's list the text is one direction. The favourite is the whole line.
            val whole = (timetable.value as? TimetableState.Ready)?.db?.lineByKey(line.key) ?: line
            services.favorites.add(SavedLine(whole.key, whole.number, whole.mode, whole.agency, whole.description, System.currentTimeMillis()))
        }
    }

    fun putBack(item: Any) = viewModelScope.launch(Dispatchers.IO) {
        when (item) {
            is SavedStop -> services.favorites.add(item)
            is SavedLine -> services.favorites.add(item)
            is SavedPlace -> services.favorites.add(item)
        }
    }

    val places: StateFlow<List<SavedPlace>> = services.favorites.places().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val recent: StateFlow<List<RecentPlace>> = services.favorites.recent().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun clearRecent() = viewModelScope.launch(Dispatchers.IO) { services.favorites.clearRecent() }

    /** The place on the edit screen. */
    val editing = MutableStateFlow<PlaceDraft?>(null)
    fun savePlace() {
        val draft = editing.value ?: return
        val at = draft.address ?: return
        val place = SavedPlace(draft.id, draft.name.trim(), draft.icon, at.name, at.area, at.point.lat, at.point.lon)
        viewModelScope.launch(Dispatchers.IO) { services.favorites.save(place) }
    }
    fun movePlace(place: SavedPlace, later: Boolean) = viewModelScope.launch(Dispatchers.IO) { services.favorites.movePlace(place.id, later) }
    fun removePlace(place: SavedPlace) = viewModelScope.launch(Dispatchers.IO) {
        services.favorites.removePlace(place.id)
        removed.value = place
    }

    /** Arrivals at the first favourites. More would come close to the limit of the live source. */
    val favoriteArrivals: StateFlow<Map<Int, StopArrivals>> = favorites
        .map { state -> state?.withoutTrains()?.stops.orEmpty().mapNotNull { it.details?.stop?.id }.take(4) }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) flowOf(emptyMap())
            else combine(ids.map { arrivalsAt(it, false) }) { list -> list.filterNotNull().associateBy { it.stopId } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), emptyMap())

    suspend fun line(routeId: Int): Line? = withContext(Dispatchers.IO) {
        (timetable.value as? TimetableState.Ready)?.db?.line(routeId)
    }

    val appUpdate: StateFlow<AppUpdateState> = services.updates.state
    val appCheck = MutableStateFlow<AppCheck?>(null)
    val appChecking = MutableStateFlow(false)
    private var appCheckedAt: Instant? = null

    /** Looks for a new version when the app opens, at most twice a day, or whenever the user [asked]. */
    fun checkApp(asked: Boolean) {
        val recent = appCheckedAt?.let { Instant.now() < it.plusSeconds(12 * 3600) } == true
        if (appChecking.value || !asked && recent) return
        appChecking.value = true
        viewModelScope.launch {
            try {
                val found = services.updates.check()
                if (found != AppCheck.UNAVAILABLE) appCheckedAt = Instant.now()
                if (asked) appCheck.value = found
            } finally {
                appChecking.value = false
            }
        }
    }

    fun installApp() { viewModelScope.launch { services.updates.downloadAndInstall() } }

    val updating = MutableStateFlow(false)
    val updateResult = MutableStateFlow<UpdateResult?>(null)
    fun updateTimetable() {
        if (updating.value) return
        updating.value = true
        viewModelScope.launch {
            try {
                updateResult.value = services.timetable.update()
            } finally {
                updating.value = false
            }
        }
    }
}
