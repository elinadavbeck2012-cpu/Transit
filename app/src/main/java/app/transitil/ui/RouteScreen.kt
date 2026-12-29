package app.transitil.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.data.Arrival
import app.transitil.data.IsraelZone
import app.transitil.data.Itinerary
import app.transitil.data.Leg
import app.transitil.data.StopArrivals
import app.transitil.data.arrivalIn
import app.transitil.data.arrivalsFor
import app.transitil.data.arriveAt
import app.transitil.data.leaveAt
import app.transitil.data.leavingNow
import app.transitil.data.minutesWith
import app.transitil.data.missesTransferAfter
import app.transitil.data.nextMorning
import app.transitil.data.restDay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** The live arrival of this very trip at the stop where the ride begins, when it is known. */
fun Leg.Ride.liveIn(arrivals: Map<Int, StopArrivals>): Pair<Arrival, Instant>? {
    val at = arrivals[from.id] ?: return null
    return arrivalIn(at.arrivals)?.takeIf { it.isLive }?.let { it to at.now }
}

/** The hour, with the day when it is not [today]. */
@Composable
fun whenText(time: Instant, today: LocalDate): String {
    val date = time.atZone(IsraelZone).toLocalDate()
    return when (ChronoUnit.DAYS.between(today, date)) {
        0L -> time.clock()
        1L -> stringResource(R.string.tomorrow) + " " + time.clock()
        else -> dayName(date) + " " + time.clock()
    }
}

@Composable
fun durationText(minutes: Int): String =
    if (minutes < 60) stringResource(R.string.line_minutes, minutes) else stringResource(R.string.hours_minutes, minutes / 60, minutes % 60)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteScreen(
    request: RouteRequest, state: RouteState, arrivals: Map<Int, StopArrivals>, permissionBlocked: Boolean, padding: PaddingValues,
    onBack: () -> Unit, onChange: (RouteRequest) -> Unit, onPickFrom: () -> Unit, onPickTo: () -> Unit, onTrip: (Itinerary) -> Unit,
    onRetry: () -> Unit, onAskPermission: () -> Unit, onAppSettings: () -> Unit, onLocationSettings: () -> Unit,
    onStopsNear: () -> Unit, onAbout: () -> Unit, now: Instant = Instant.now(),
    /** Null when the destination is already saved. */
    onSavePlace: (() -> Unit)? = null,
    /** Opens the trains, or closes them when the route is by train. */
    onTrains: () -> Unit = {},
) {
    /** 1 to leave at a time, 2 to arrive by one, 0 when closed. */
    var choosingTime by rememberSaveable { mutableIntStateOf(0) }
    val today = now.atZone(IsraelZone).toLocalDate()
    LazyColumn(
        Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                Text(stringResource(if (request.trains) R.string.trains else R.string.route_title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                if (request.trains) ExitTrains(onTrains)
            }
        }
        item {
            Section(null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        End(R.string.route_from, request.from?.name ?: stringResource(R.string.my_place), request.from?.area.orEmpty(), onPickFrom)
                        HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        End(R.string.route_to, request.to.name, request.to.area, onPickTo)
                    }
                    // The destination cannot be "my location", so there is nothing to swap until an origin is chosen.
                    if (request.from != null) IconButton({ onChange(request.copy(from = request.to, to = request.from)) }) {
                        Icon(painterResource(R.drawable.ic_swap), stringResource(R.string.route_swap))
                    }
                }
            }
        }
        item {
            val time = request.time
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(time == null, { onChange(request.copy(time = null, arriveBy = false, last = false)) }, { Text(stringResource(R.string.leave_now)) })
                val leaving = time != null && !request.arriveBy
                FilterChip(leaving, { choosingTime = 1 }, {
                    Text(if (leaving) stringResource(R.string.leave_at, whenText(time!!, today)) else stringResource(R.string.time_leave))
                })
                val arriving = time != null && request.arriveBy && !request.last
                FilterChip(arriving, { choosingTime = 2 }, {
                    Text(if (arriving) stringResource(R.string.arrive_by, whenText(time!!, today)) else stringResource(R.string.time_arrive))
                })
                FilterChip(request.last, { onChange(request.copy(time = nextMorning(now), arriveBy = true, last = true)) }, { Text(stringResource(R.string.time_last)) })
                TextButton(onRetry) { Text(stringResource(R.string.refresh)) }
            }
            if (request.last) {
                val first = nextMorning(now).atZone(IsraelZone)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (0L..6L).forEach { i ->
                        val end = first.plusDays(i).toInstant()
                        FilterChip(end == time, { onChange(request.copy(time = end)) }, {
                            Text(if (i == 0L) stringResource(R.string.today) else dayName(first.toLocalDate().plusDays(i - 1)))
                        })
                    }
                }
                Text(stringResource(R.string.last_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        restDay(if (request.last) request.time!!.minusSeconds(12 * 3600) else request.time ?: now)?.let { item { RestDayCard(it) } }
        when (state) {
            RouteState.NeedsPermission -> item {
                MessageCard(
                    stringResource(R.string.route_needs_permission),
                    stringResource(if (permissionBlocked) R.string.open_settings else R.string.nearby_permission_button),
                    onAction = if (permissionBlocked) onAppSettings else onAskPermission,
                )
                TextButton(onPickFrom) { Text(stringResource(R.string.route_choose_origin)) }
            }
            RouteState.LocationOff -> item {
                MessageCard(stringResource(R.string.nearby_off), stringResource(R.string.open_settings), onAction = onLocationSettings)
                TextButton(onPickFrom) { Text(stringResource(R.string.route_choose_origin)) }
            }
            RouteState.Locating -> item { MessageCard(stringResource(R.string.route_locating), stringResource(R.string.route_choose_origin), onAction = onPickFrom) }
            RouteState.Loading -> item { MessageCard(stringResource(R.string.route_loading)) }
            RouteState.Unavailable -> item { MessageCard(stringResource(R.string.route_unavailable), stringResource(R.string.retry), onAction = onRetry) }
            is RouteState.Found -> {
                val leavingNow = request.time == null && !request.trains
                val trips = if (leavingNow) leavingNow(state.trips, arrivals, now) else state.trips
                if (trips.isEmpty()) item {
                    MessageCard(state.lastLeft?.let { stringResource(R.string.last_left, whenText(it, today)) } ?: stringResource(R.string.route_none))
                }
                val wanted = request.time ?: state.askedAt
                if (!request.arriveBy && trips.isNotEmpty() && Duration.between(wanted, trips.minOf { it.start }) > Duration.ofHours(1)) item {
                    MessageCard(stringResource(R.string.route_gap, whenText(trips.minOf { it.start }, today)))
                }
                val fewest = trips.minOfOrNull { it.transfers }
                val shortestWalk = trips.minOfOrNull { it.walkMinutes }
                // For leaving now the order is by the next vehicle, so the first to get there may be further down.
                val best = if (leavingNow && trips.firstOrNull()?.rides?.isNotEmpty() == true)
                    trips.indices.filter { trips[it].rides.isNotEmpty() }.minBy { trips[it].arriveAt(trips[it].rides.first().liveIn(arrivals)?.first) }
                else 0
                trips.forEachIndexed { i, trip ->
                    item(key = i) {
                        val tags = buildList {
                            if (request.last && i == 0) add(stringResource(R.string.tag_last))
                            if (trips.size > 1) {
                                if (i == best && !request.last) add(
                                    // A walk further down may be faster, and then the first one is only the first of the rides.
                                    if (trips[best].rides.isNotEmpty() && trips.any { it.rides.isEmpty() }) stringResource(if (request.arriveBy) R.string.tag_last_leave_ride else R.string.tag_first_ride)
                                    else stringResource(if (request.arriveBy) R.string.tag_last_leave else R.string.tag_first),
                                )
                                if (trips.any { it.transfers != fewest } && i == trips.indexOfFirst { it.transfers == fewest }) add(stringResource(R.string.tag_transfers))
                                if (trips.any { it.walkMinutes != shortestWalk } && i == trips.indexOfFirst { it.walkMinutes == shortestWalk }) add(stringResource(R.string.tag_walk))
                            }
                        }
                        TripCard(trip, tags, arrivals, now, leavingNow) { onTrip(trip) }
                    }
                }
                item {
                    Text(stringResource(R.string.route_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onAbout) { Text(stringResource(R.string.route_source)) }
                }
            }
        }
        item {
            if (onSavePlace != null) TextButton(onSavePlace) { Text(stringResource(R.string.save_destination)) }
            if (!request.trains) TextButton(onTrains) { Text(stringResource(R.string.trains_instead)) }
            if (!request.trains) TextButton(onStopsNear) { Text(stringResource(R.string.stops_near_destination)) }
        }
    }
    if (choosingTime != 0) TimeDialog(request, choosingTime == 2, now, { choosingTime = 0 }) { choosingTime = 0; onChange(it) }
}

@Composable
private fun End(label: Int, name: String, area: String, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
) {
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(if (area.isEmpty() || area == name) name else "$name, $area", style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripCard(trip: Itinerary, tags: List<String>, arrivals: Map<Int, StopArrivals>, now: Instant, leavingNow: Boolean, onClick: () -> Unit) {
    val first = trip.rides.firstOrNull()
    val live = first?.liveIn(arrivals)?.first
    val at = arrivals[first?.from?.id]
    val clock = at?.now ?: now
    val today = now.atZone(IsraelZone).toLocalDate()
    // The same as on the screen of the trip, so that the two never disagree.
    val lines = if (first == null || at == null || trip.start > clock.plusSeconds(3600)) emptyList() else trip.arrivalsFor(first, at.arrivals, clock).map { it.first() }
    Section(null) {
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (tags.isNotEmpty()) Text(tags.joinToString(" · "), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    whenText(trip.leaveAt(live), today) + " – " + trip.arriveAt(live).clock(),
                    Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                )
                val untilThere = Duration.between(clock, trip.arriveAt(live)).toMinutes().toInt()
                if (leavingNow && untilThere in 0..180) Column(horizontalAlignment = Alignment.End) {
                    Text(durationText(untilThere), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.until_there), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Text(durationText(trip.minutesWith(live)), style = MaterialTheme.typography.titleMedium)
            }
            if (first == null) Text(stringResource(R.string.walk_only), style = MaterialTheme.typography.bodyLarge)
            else {
                if (lines.isNotEmpty()) NearestOfLines(lines, clock)
                if (lines.isEmpty() || trip.transfers > 0) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    trip.rides.forEachIndexed { i, ride ->
                        if (i > 0) Text("›")
                        LineBadge(ride.line.number, ride.line.mode)
                        if (ride.also.isNotEmpty()) Text(
                            stringResource(R.string.or_lines, ride.also.joinToString(", ") { isolate(it.number) }), style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Text(
                    listOfNotNull(
                        when (trip.transfers) {
                            0 -> stringResource(R.string.direct)
                            1 -> stringResource(R.string.one_transfer)
                            else -> stringResource(R.string.transfers, trip.transfers)
                        },
                        if (trip.walkMinutes == 0) null else stringResource(R.string.walk_total, trip.walkMinutes),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val boardAt = (live?.time ?: first.start).clock()
                Text(
                    if (first.line.number.isEmpty()) stringResource(R.string.board_at, first.from.name, boardAt)
                    else stringResource(R.string.board_line_at, isolate(first.line.number), first.from.name, boardAt),
                    style = MaterialTheme.typography.bodyMedium,
                )
                // The next vehicle is shown even when it cannot be reached, so the walk to it must be in view.
                (trip.legs.first() as? Leg.Walk)?.let { Duration.between(it.start, it.end).toMinutes().toInt() }?.takeIf { it > 0 }?.let {
                    Text(stringResource(R.string.walk_to_stop, it), style = MaterialTheme.typography.bodyMedium)
                }
                val last = trip.rides.firstOrNull { it.isLast }
                if (last != null) Text(
                    if (last.line.number.isEmpty()) stringResource(R.string.last_train_today) else stringResource(R.string.last_line_today, isolate(last.line.number)),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (lines.isEmpty() && live != null) NextArrival(live, clock)
                if (trip.missesTransferAfter(first, live)) Text(stringResource(R.string.may_miss), style = MaterialTheme.typography.titleSmall)
                val source = when {
                    live == null -> R.string.times_planned
                    trip.transfers == 0 -> R.string.times_live
                    else -> R.string.times_live_start
                }
                Text(stringResource(source), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(request: RouteRequest, arriving: Boolean, now: Instant, onDismiss: () -> Unit, onDone: (RouteRequest) -> Unit) {
    val today = now.atZone(IsraelZone).toLocalDate()
    val shown = (request.time?.takeIf { !request.last } ?: now).atZone(IsraelZone)
    var arrive by remember { mutableStateOf(arriving) }
    var day by remember { mutableIntStateOf(ChronoUnit.DAYS.between(today, shown.toLocalDate()).toInt().coerceIn(0, 6)) }
    val clock = rememberTimePickerState(shown.hour, shown.minute, is24Hour = true)
    AlertDialog(
        onDismiss,
        title = { Text(stringResource(R.string.time_title)) },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        confirmButton = {
            TextButton({
                val time = today.plusDays(day.toLong()).atTime(LocalTime.of(clock.hour, clock.minute)).atZone(IsraelZone).toInstant()
                onDone(request.copy(time = time, arriveBy = arrive, last = false))
            }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            TextButton({ onDone(request.copy(time = null, arriveBy = false, last = false)) }) { Text(stringResource(R.string.leave_now)) }
            TextButton(onDismiss) { Text(stringResource(R.string.cancel)) }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Tabs(listOf(R.string.time_leave, R.string.time_arrive), if (arrive) 1 else 0, Modifier.horizontalScroll(rememberScrollState())) { arrive = it == 1 }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (0..6).forEach { i ->
                        FilterChip(i == day, { day = i }, { Text(if (i == 0) stringResource(R.string.today) else dayName(today.plusDays(i.toLong()))) })
                    }
                }
                TimeInput(clock)
            }
        },
    )
}
