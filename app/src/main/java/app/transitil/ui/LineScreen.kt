package app.transitil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.transitil.R
import app.transitil.data.GeoPoint
import app.transitil.data.IsraelZone
import app.transitil.data.Line
import app.transitil.data.LineDirection
import app.transitil.data.LineLive
import app.transitil.data.Stop
import app.transitil.data.StopArrivals
import app.transitil.data.stopNear
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.time.LocalDate

sealed interface LineState {
    data object Loading : LineState
    data object Missing : LineState
    data class Found(val line: Line) : LineState
}

/** What the line screen needs to know about the stop where the user boards. */
class Boarding(
    /** Any platform of a station, the station itself, or null when no stop was chosen. */
    val stopIds: Set<Int> = emptySet(),
    val arrivals: StopArrivals? = null,
)

@Composable
fun LineScreen(
    state: LineState, dark: Boolean, me: GeoPoint?, padding: PaddingValues,
    boarding: Boarding = Boarding(),
    times: suspend (LocalDate, Int, Set<Int>) -> List<Instant> = { _, _, _ -> emptyList() },
    today: LocalDate = LocalDate.now(IsraelZone),
    onBack: () -> Unit, onStop: (Stop) -> Unit, onAbout: () -> Unit, onRefresh: () -> Unit = {},
    /** Follows a bus: the next one to the given stop of the line, or the nearest one when that is null. */
    live: (LineDirection, Int?) -> Flow<LineLive> = { _, _ -> emptyFlow() },
) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var dayOffset by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
            val line = (state as? LineState.Found)?.line ?: return@Row
            val direction = line.directions[index % line.directions.size]
            LineBadge(line.number, line.mode)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.towards, direction.headsign), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Text(line.agency, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            line.ref?.let { LineStar(it) }
            if (line.directions.size > 1) TextButton({ index = (index + 1) % line.directions.size }, Modifier.heightIn(min = 48.dp)) {
                Icon(painterResource(R.drawable.ic_swap), stringResource(R.string.change_direction))
            }
        }
        when (state) {
            LineState.Loading -> Unit
            LineState.Missing -> Column(Modifier.padding(16.dp)) { MessageCard(stringResource(R.string.line_missing)) }
            is LineState.Found -> {
                val direction = state.line.directions[index % state.line.directions.size]
                val points = direction.stops.map { it.stop.point }
                val board = direction.stops.indexOfFirst { it.stop.id in boarding.stopIds || it.stop.parent in boarding.stopIds }
                val coming = boarding.arrivals?.let { a -> a.arrivals.filter { it.isLive && it.line.routeId in direction.routeIds }.mapNotNull { v -> a.positions[v.vehicle?.journey] } }.orEmpty()
                val bus by remember(direction.routeId, board) { live(direction, board.takeIf { it >= 0 }) }.collectAsStateWithLifecycle(LineLive.Off)
                val followed = bus as? LineLive.Bus
                Box(Modifier.fillMaxWidth().weight(.6f)) {
                    TransitMap(
                        dark, stringResource(R.string.map_label),
                        CameraTarget(direction.path.ifEmpty { points }, 14.0, "line-${direction.routeId}"),
                        Modifier.fillMaxSize(), path = direction.path, pathStops = points, me = me, vehicles = coming.ifEmpty { listOfNotNull(followed?.position) },
                    )
                    MapCredit(onAbout, Modifier.align(Alignment.BottomEnd))
                }
                val list = rememberLazyListState()
                // Start at the user's stop, with the one before it in view. Again once the arrivals appear, because they take room from the list.
                LaunchedEffect(direction.routeId, board, tab, boarding.arrivals == null) {
                    if (tab == 0) list.scrollToItem(if (board > 2) board else 0)
                }
                // Without a stop of the user's, start at the next stop of the bus. Only once, so the list does not run away from the finger.
                val upcoming = followed?.times?.keys?.minOrNull()
                LaunchedEffect(direction.routeId, tab, upcoming == null) { if (tab == 0 && board < 0 && upcoming != null) list.scrollToItem(upcoming) }
                val from = direction.stops.getOrNull(board) ?: direction.stops.first()
                if (board >= 0) boarding.arrivals?.let { NextOnLine(it, direction, board, onRefresh) }
                Tabs(listOf(R.string.tab_stops, R.string.tab_timetable), tab, Modifier.padding(top = 4.dp)) { tab = it }
                if (tab == 0) LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(vertical = 8.dp)) {
                    item {
                        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
                            Text(stringResource(R.string.line_stops, direction.stops.size), style = MaterialTheme.typography.titleMedium)
                            Text(liveNote(bus), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (direction.path.isEmpty()) Text(stringResource(R.string.line_no_path), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    itemsIndexed(direction.stops) { i, item ->
                        val minutes = item.minutesFromStart - if (board >= 0) from.minutesFromStart else 0
                        StopOnLine(i, item.stop, minutes.takeIf { it >= 0 && (board < 0 || i > board) }, if (board < 0) null else i - board,
                            i == 0, i == direction.stops.lastIndex, followed) { onStop(item.stop) }
                    }
                } else Timetable(Modifier.weight(1f), from.stop, direction, today, dayOffset, { dayOffset = it }, times)
            }
        }
    }
}

@Composable
private fun liveNote(live: LineLive): String = when (live) {
    LineLive.Off -> stringResource(R.string.line_times_note)
    LineLive.Checking -> stringResource(R.string.line_live_checking)
    LineLive.NeedsLocation -> stringResource(R.string.line_live_location)
    LineLive.NoBus -> stringResource(R.string.line_live_none)
    LineLive.Unavailable -> stringResource(R.string.line_live_unavailable)
    is LineLive.Bus -> stringResource(
        if (live.nearest) R.string.line_live_nearest else R.string.line_live_next,
        Duration.between(live.checkedAt, live.now).seconds.coerceAtLeast(0).toInt(),
    )
}

@Composable
private fun NextOnLine(state: StopArrivals, direction: LineDirection, board: Int, onRefresh: () -> Unit) {
    val next = state.arrivals.filter { it.line.routeId in direction.routeIds }.take(2)
    Section(null, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(direction.stops[board].stop.name, Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), style = MaterialTheme.typography.titleMedium)
        if (next.isEmpty()) Text(stringResource(R.string.line_no_arrivals), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            next.forEach { arrival ->
                NextArrival(arrival, state.now)
                val near = state.positions[arrival.vehicle?.journey]?.let { direction.stopNear(it, board) }
                if (near != null) Text(
                    when (val left = board - near) {
                        0 -> stringResource(R.string.bus_here)
                        1 -> stringResource(R.string.bus_one_stop, direction.stops[near].stop.name)
                        else -> stringResource(R.string.bus_stops, direction.stops[near].stop.name, left)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        LiveNote(state, Modifier.padding(start = 16.dp, end = 8.dp), onRefresh)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Timetable(
    modifier: Modifier, stop: Stop, direction: LineDirection, today: LocalDate, offset: Int, onOffset: (Int) -> Unit,
    times: suspend (LocalDate, Int, Set<Int>) -> List<Instant>,
) {
    val date = today.plusDays(offset.toLong())
    val found by produceState<List<Instant>?>(null, stop.id, direction.routeId, date) {
        value = null
        value = times(date, stop.id, direction.routeIds)
    }
    Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (0..6).forEach { i ->
                val label = if (i == 0) stringResource(R.string.today) else dayName(today.plusDays(i.toLong()))
                FilterChip(i == offset, { onOffset(i) }, { Text(label) })
            }
        }
        Text(stringResource(R.string.times_at, stop.name), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.by_timetable), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        val list = found
        if (list != null && list.isEmpty()) Text(stringResource(R.string.no_trips_that_day), Modifier.padding(horizontal = 16.dp))
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            list.orEmpty().forEach { Text(it.clock(), Modifier.widthIn(min = 48.dp), style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

/** [ahead] counts stops from where the user boards, and is null when that is unknown. */
@Composable
private fun StopOnLine(index: Int, stop: Stop, minutes: Int?, ahead: Int?, first: Boolean, last: Boolean, bus: LineLive.Bus?, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .background(if (ahead == 0) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .heightIn(min = 48.dp).height(IntrinsicSize.Min).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.width(14.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxHeight()) {
                Box(Modifier.weight(1f).width(3.dp).then(if (first) Modifier else Modifier.background(color)))
                Box(Modifier.weight(1f).width(3.dp).then(if (last) Modifier else Modifier.background(color)))
            }
            Box(Modifier.size(14.dp).background(color, CircleShape))
            Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.background, CircleShape))
        }
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(stop.name, style = MaterialTheme.typography.bodyLarge)
            val note = when {
                ahead == null -> stopSubtitle(stop)
                ahead == 0 -> stringResource(R.string.your_stop)
                ahead == 1 -> stringResource(R.string.next_stop)
                ahead > 1 -> stringResource(R.string.stops_ahead, ahead)
                else -> stringResource(R.string.passed_stop)
            }
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val time = bus?.times?.get(index)
        if (bus != null) {
            if (time != null) StopTimeText(time, bus.now)
        } else if (minutes != null) Text(stringResource(R.string.line_minutes, minutes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StopStar(stop)
    }
}
