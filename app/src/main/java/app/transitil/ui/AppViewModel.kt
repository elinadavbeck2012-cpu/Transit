package app.transitil.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.transitil.Services
import app.transitil.data.ArrivalsWatcher
import app.transitil.data.GeoPoint
import app.transitil.data.Line
import app.transitil.data.LineRef
import app.transitil.data.Place
import app.transitil.data.Stop
import app.transitil.data.StopArrivals
import app.transitil.data.TimetableDb
import app.transitil.data.TimetableState
import app.transitil.data.UpdateResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

data class NearbyStop(val stop: Stop, val meters: Int, val lines: List<LineRef>)

sealed interface NearbyState {
    data object NeedsPermission : NearbyState
    data object LocationOff : NearbyState
    data object Locating : NearbyState
    data class Found(val stops: List<NearbyStop>) : NearbyState
}

enum class PlacesStatus { IDLE, LOADING, DONE, UNAVAILABLE }

data class SearchResults(
    val query: String = "",
    val lines: List<LineRef> = emptyList(),
    val stops: List<Stop> = emptyList(),
    val places: List<Place> = emptyList(),
    val placesStatus: PlacesStatus = PlacesStatus.IDLE,
) {
    val isEmpty get() = lines.isEmpty() && stops.isEmpty() && places.isEmpty() && placesStatus == PlacesStatus.DONE
}

/** What the map should show next. */
sealed interface MapTarget {
    data class AtStop(val stopId: Int) : MapTarget
    data class AtPlace(val place: Place) : MapTarget
}

/** [members] are the platforms when the stop is a station. */
data class StopDetails(val stop: Stop, val lines: List<LineRef>, val members: Set<Int> = emptySet())

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class AppViewModel(private val services: Services) : ViewModel() {
    val timetable: StateFlow<TimetableState> = services.timetable.state

    private val locationSettings = MutableStateFlow(readLocationSettings())
    private fun readLocationSettings() = services.location.hasPermission() to services.location.isEnabled()

    /** Called when the app returns to the front or a permission dialog closes. */
    fun refreshLocationSettings() { locationSettings.value = readLocationSettings() }

    val location: StateFlow<GeoPoint?> = locationSettings
        .flatMapLatest { (allowed, on) -> if (allowed && on) services.location.updates() else flowOf<GeoPoint?>(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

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

    private val query = MutableStateFlow("")
    private val retry = MutableStateFlow(0)
    val queryText: StateFlow<String> = query
    fun setQuery(text: String) { query.value = text }
    fun retryPlaces() { retry.value++ }

    val results: StateFlow<SearchResults> = combine(query, retry, timetable) { q, _, state -> q.trim() to state }
        .flatMapLatest { (q, state) ->
            flow {
                if (q.isEmpty()) {
                    emit(SearchResults())
                    return@flow
                }
                delay(120)
                val near = location.value
                val db = (state as? TimetableState.Ready)?.db
                val hasLetters = q.any { it.isLetter() }
                val wantsPlaces = q.length >= 3 && hasLetters
                val local = SearchResults(
                    query = q,
                    lines = db?.searchLines(q, near, 12).orEmpty(),
                    stops = db?.searchStops(q, near, if (wantsPlaces) 5 else 15).orEmpty(),
                    placesStatus = if (wantsPlaces) PlacesStatus.LOADING else PlacesStatus.DONE,
                )
                emit(local)
                if (!wantsPlaces) return@flow
                // Ask the outside service only once typing pauses.
                delay(450)
                emit(
                    try {
                        local.copy(places = services.places.search(q, near), placesStatus = PlacesStatus.DONE)
                    } catch (e: IOException) {
                        local.copy(placesStatus = PlacesStatus.UNAVAILABLE)
                    },
                )
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), SearchResults())

    val mapTarget = MutableStateFlow<MapTarget?>(null)

    val stopDetails: StateFlow<StopDetails?> = combine(mapTarget, timetable) { target, state ->
        val db = (state as? TimetableState.Ready)?.db
        if (target is MapTarget.AtStop && db != null) db.station(target.stopId)?.let { StopDetails(it, db.linesAt(it.id), db.platforms(it.id)) } else null
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    val stopsNearPlace: StateFlow<List<NearbyStop>?> = combine(mapTarget, timetable) { target, state ->
        val db = (state as? TimetableState.Ready)?.db
        if (target is MapTarget.AtPlace && db != null) db.nearbyWithLines(target.place.point, 6) else null
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    private val watcher = ArrivalsWatcher(services.realtime)
    private val refreshes = MutableSharedFlow<Unit>()
    fun refreshArrivals() { viewModelScope.launch { refreshes.emit(Unit) } }

    /** Live and planned arrivals at a stop, for as long as the result is collected. */
    private fun arrivalsAt(stopId: Int, watchRoutes: Boolean): Flow<StopArrivals?> = timetable.flatMapLatest { state ->
        val db = (state as? TimetableState.Ready)?.db
        val stop = db?.station(stopId)
        if (stop == null) flowOf<StopArrivals?>(null) else watcher.watch(db, stop, refreshes, watchRoutes)
    }.flowOn(Dispatchers.IO)

    val stopArrivals: StateFlow<StopArrivals?> = mapTarget
        .flatMapLatest { if (it is MapTarget.AtStop) arrivalsAt(it.stopId, true) else flowOf<StopArrivals?>(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    /** Arrivals at the three nearest stops. More would come close to the limit of the live source. */
    val nearbyArrivals: StateFlow<Map<Int, StopArrivals>> = nearby
        .map { state -> (state as? NearbyState.Found)?.stops.orEmpty().take(3).map { it.stop.id } }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) flowOf(emptyMap())
            else combine(ids.map { arrivalsAt(it, false) }) { list -> list.filterNotNull().associateBy { it.stopId } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), emptyMap())

    /** The stop where the user boards the line that is open. */
    private val lineStop = MutableStateFlow<Int?>(null)
    fun setLineStop(id: Int?) { lineStop.value = id }
    val lineArrivals: StateFlow<StopArrivals?> = lineStop
        .flatMapLatest { id -> if (id == null) flowOf<StopArrivals?>(null) else arrivalsAt(id, true) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    suspend fun lineTimes(date: LocalDate, stopId: Int, routes: Set<Int>): List<Instant> = withContext(Dispatchers.IO) {
        (timetable.value as? TimetableState.Ready)?.db?.timesOn(date, stopId, routes).orEmpty()
    }

    val stopsGeoJson: StateFlow<String?> = timetable
        .mapLatest { (it as? TimetableState.Ready)?.db?.stopsGeoJson() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Lazily, null)

    suspend fun line(routeId: Int): Line? = withContext(Dispatchers.IO) {
        (timetable.value as? TimetableState.Ready)?.db?.line(routeId)
    }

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
