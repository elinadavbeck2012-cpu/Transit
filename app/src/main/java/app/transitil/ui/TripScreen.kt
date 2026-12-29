package app.transitil.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.data.GeoPoint
import app.transitil.data.IsraelZone
import app.transitil.data.Itinerary
import app.transitil.data.Leg
import app.transitil.data.LineRef
import app.transitil.data.StopArrivals
import app.transitil.data.arrivalsFor
import app.transitil.data.arriveAt
import app.transitil.data.lateBy
import app.transitil.data.leaveAt
import app.transitil.data.minutesWith
import app.transitil.data.missesTransferAfter
import java.time.Duration
import java.time.Instant

@Composable
fun TripScreen(
    trip: Itinerary, destination: String, arrivals: Map<Int, StopArrivals>, dark: Boolean, me: GeoPoint?, padding: PaddingValues,
    onBack: () -> Unit, onLine: (LineRef, Int?) -> Unit, onRefresh: () -> Unit, onAbout: () -> Unit, now: Instant = Instant.now(),
    /** Set when this is a trip among the trains. */
    onExitTrains: (() -> Unit)? = null,
) {
    val today = now.atZone(IsraelZone).toLocalDate()
    val path = remember(trip) { trip.legs.flatMap { it.path } }
    val changes = remember(trip) { trip.rides.flatMap { listOf(it.from.point, it.to.point) } }
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
            Column(Modifier.weight(1f)) {
                val live = trip.rides.firstOrNull()?.liveIn(arrivals)?.first
                val leave = trip.leaveAt(live)
                val left = Duration.between(now, leave).seconds
                Text(when {
                    left < -120 -> stringResource(R.string.leave_passed, whenText(leave, today))
                    left <= 60 -> stringResource(R.string.leave_right_now)
                    else -> stringResource(R.string.leave_time, whenText(leave, today))
                }, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(if (live != null && trip.transfers == 0) R.string.arrive_at_live else R.string.arrive_at, whenText(trip.arriveAt(live), today)) + " · " + durationText(trip.minutesWith(live)),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onExitTrains != null) ExitTrains(onExitTrains)
        }
        Box(Modifier.fillMaxWidth().weight(.6f)) {
            TransitMap(
                dark, stringResource(R.string.map_label), CameraTarget(path.ifEmpty { changes }, 15.0, "trip-${trip.start}-${trip.end}-${path.size}"),
                Modifier.fillMaxSize(), path = path, pathStops = changes, pin = path.lastOrNull(), me = me,
            )
            MapCredit(onAbout, Modifier.align(Alignment.BottomEnd))
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { TripAlertButton(trip, now) }
            itemsIndexed(trip.legs) { i, leg ->
                when (leg) {
                    is Leg.Walk -> Walk(leg, (trip.legs.getOrNull(i + 1) as? Leg.Ride)?.from?.name ?: destination)
                    is Leg.Ride -> Ride(trip, leg, arrivals, onLine, onRefresh)
                }
            }
            item { TextButton(onAbout) { Text(stringResource(R.string.route_source)) } }
        }
    }
}

@Composable
private fun Walk(leg: Leg.Walk, to: String) = Column(Modifier.padding(horizontal = 16.dp).semantics(mergeDescendants = true) {}) {
    Text(stringResource(R.string.walk_to, to), style = MaterialTheme.typography.titleMedium)
    Text(
        Duration.between(leg.start, leg.end).toMinutes().toInt().let { minutes ->
            leg.meters?.let { stringResource(R.string.walk_length, minutes, distanceText(it)) } ?: stringResource(R.string.walk_unknown, minutes)
        },
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Ride(trip: Itinerary, ride: Leg.Ride, arrivals: Map<Int, StopArrivals>, onLine: (LineRef, Int?) -> Unit, onRefresh: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val live = ride.liveIn(arrivals)
    val late = ride.lateBy(live?.first)
    val at = arrivals[ride.from.id]
    val lines = at?.let { trip.arrivalsFor(ride, it.arrivals, it.now) }.orEmpty()
    val side = Modifier.padding(horizontal = 16.dp)
    Section(null) {
        Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(side, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LineBadge(ride.line.number, ride.line.mode)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.towards, ride.line.description), style = MaterialTheme.typography.titleMedium)
                    Text(ride.line.agency, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (lines.isEmpty() && ride.also.isNotEmpty()) Text(stringResource(R.string.also_lines, ride.also.joinToString(", ") { isolate(it.number) }), side, style = MaterialTheme.typography.bodyMedium)
            TimeRow(stringResource(R.string.get_on, ride.from.name), ride.from.code, ride.start.plus(late), side)
            if (lines.isNotEmpty()) {
                if (lines.size > 1) Text(stringResource(R.string.fitting_lines), side, style = MaterialTheme.typography.titleSmall)
                lines.forEach { line -> key(line.first().line.key, line.first().line.description) { LineArrivals(line, at!!.now, at.stopId) { onLine(it.line, ride.from.id) } } }
            }
            at?.let { LiveNote(it, side, onRefresh) }
            if (trip.missesTransferAfter(ride, live?.first)) Text(stringResource(R.string.may_miss), side, style = MaterialTheme.typography.titleSmall)
            if (ride.isLast) Row(side) { LastText() }
            val minutes = Duration.between(ride.start, ride.end).toMinutes().toInt()
            val count = ride.stops.size - 1
            Text(
                if (count == 1) stringResource(R.string.ride_one_stop, minutes) else stringResource(R.string.ride_length, count, minutes),
                side, style = MaterialTheme.typography.titleSmall,
            )
            if (count > 1) TextButton({ open = !open }, side) { Text(stringResource(if (open) R.string.hide_stops else R.string.show_stops)) }
            if (open) ride.stops.drop(1).dropLast(1).forEach { TimeRow(it.name, it.code, it.time.plus(late), side) }
            TimeRow(stringResource(R.string.get_off, ride.to.name), ride.to.code, ride.end.plus(late), side)
            Text(stringResource(if (live != null) R.string.ride_times_live else R.string.by_timetable), side, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ onLine(ride.line, ride.from.id) }, side) { Text(stringResource(R.string.open_line)) }
        }
    }
}

@Composable
private fun TimeRow(name: String, code: String, time: Instant, modifier: Modifier) = Row(
    modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        if (code.isNotEmpty()) Text(stringResource(R.string.stop_code, isolate(code)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(time.clock(), style = MaterialTheme.typography.bodyLarge)
}
