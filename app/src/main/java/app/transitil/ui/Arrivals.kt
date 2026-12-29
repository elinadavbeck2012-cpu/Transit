package app.transitil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.data.Arrival
import app.transitil.data.ArrivalStatus
import app.transitil.data.IsraelZone
import app.transitil.data.LIVE_MAX_AGE
import app.transitil.data.LiveState
import app.transitil.data.StopArrivals
import app.transitil.data.StopTime
import app.transitil.data.byLine
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val Clock = DateTimeFormatter.ofPattern("HH:mm")
fun Instant.clock(): String = isolate(atZone(IsraelZone).format(Clock))

@Composable
fun dayName(date: LocalDate): String = stringResource(
    listOf(R.string.monday, R.string.tuesday, R.string.wednesday, R.string.thursday, R.string.friday, R.string.saturday, R.string.sunday)[date.dayOfWeek.value - 1],
)

/** These colours are used for the state of an arrival and nowhere else, and never without words. */
private fun ArrivalStatus.colors(dark: Boolean): Pair<Color, Color> = when (this) {
    ArrivalStatus.ON_TIME -> Color(0xFF1C7A3E) to Color.White
    ArrivalStatus.LATE -> Color(0xFFFFD23F) to Color(0xFF2B2200)
    ArrivalStatus.OFF_ROUTE -> Color(0xFFC62828) to Color.White
    ArrivalStatus.SCHEDULED -> if (dark) Color(0xFF33423F) to Color(0xFFEDF4F2) else Color(0xFFDDE4E2) to Color(0xFF10211F)
}

@Composable
private fun statusText(arrival: Arrival): String {
    val delay = arrival.delayMinutes
    if (arrival.isDue) return stringResource(R.string.arriving_now)
    return when (arrival.status) {
        ArrivalStatus.SCHEDULED -> stringResource(R.string.by_timetable)
        ArrivalStatus.OFF_ROUTE -> stringResource(R.string.live_off_route)
        ArrivalStatus.LATE ->
            if (delay != null && delay >= 2) stringResource(R.string.live_late_by, delay) else stringResource(R.string.live_late)
        ArrivalStatus.ON_TIME -> when {
            delay == null -> stringResource(R.string.live)
            delay <= -2 -> stringResource(R.string.live_early_by, -delay)
            else -> stringResource(R.string.live_on_time)
        }
    }
}

/** Minutes for the coming hour, otherwise the hour itself. */
@Composable
private fun waitText(time: Instant, now: Instant): String {
    val minutes = Math.floorDiv(Duration.between(now, time).seconds, 60)
    return when {
        minutes < 1 -> stringResource(R.string.now)
        minutes < 60 -> stringResource(R.string.line_minutes, minutes.toInt())
        else -> time.clock()
    }
}

@Composable
fun TimePill(arrival: Arrival, now: Instant, modifier: Modifier = Modifier) = TimePill(arrival.time, arrival.status, now, modifier)

@Composable
private fun TimePill(time: Instant, status: ArrivalStatus, now: Instant, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.let { it.red + it.green + it.blue < 1.5f }
    val (back, front) = status.colors(dark)
    Row(
        modifier.widthIn(min = 64.dp).background(back, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
        Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        if (status != ArrivalStatus.SCHEDULED) Icon(painterResource(R.drawable.ic_live), null, Modifier.size(12.dp), tint = front)
        Text(waitText(time, now), color = front, style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}

/** When a followed bus gets to a stop. Only times that the live source gave look like live ones. */
@Composable
fun StopTimeText(stop: StopTime, now: Instant) {
    if (stop.checked) Column(horizontalAlignment = Alignment.CenterHorizontally) {
        TimePill(stop.time, stop.status, now)
        Text(shortStatus(stop.status), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else Text(
        stringResource(R.string.about_time, waitText(stop.time, now)),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun ArrivalRow(arrival: Arrival, now: Instant, stopId: Int, onClick: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Row(
        Modifier.weight(1f).clickable(onClick = onClick).semantics(mergeDescendants = true) {}
            .heightIn(min = 56.dp).padding(start = 16.dp, end = if (LocalAlerts.current == null) 16.dp else 0.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LineBadge(arrival.line.number, arrival.line.mode)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.towards, arrival.line.description), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(statusText(arrival), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (arrival.isLast) LastText()
            if (arrival.platform.isNotEmpty()) Text(
                stringResource(R.string.platform, isolate(arrival.platform)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            TimePill(arrival, now)
            if (Duration.between(now, arrival.time) < Duration.ofHours(1)) Text(
                arrival.time.clock(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            ) else {
                val days = ChronoUnit.DAYS.between(now.atZone(IsraelZone).toLocalDate(), arrival.time.atZone(IsraelZone).toLocalDate())
                if (days > 0) Text(
                    if (days == 1L) stringResource(R.string.tomorrow) else dayName(arrival.time.atZone(IsraelZone).toLocalDate()),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    ArrivalBell(arrival, stopId)
}

@Composable
fun LastText() = Text(stringResource(R.string.last_today), style = MaterialTheme.typography.titleSmall)

/** The arrivals after the first one: small, each in the colour of its own state, with the word for it below. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LaterTimes(later: List<Arrival>, now: Instant, modifier: Modifier = Modifier) = FlowRow(
    modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    val dark = MaterialTheme.colorScheme.background.let { it.red + it.green + it.blue < 1.5f }
    val today = now.atZone(IsraelZone).toLocalDate()
    later.take(LATER_SHOWN).forEach { arrival ->
        val (back, front) = arrival.status.colors(dark)
        val time = if (Duration.between(now, arrival.time) < Duration.ofHours(1)) waitText(arrival.time, now) else whenText(arrival.time, today)
        val spoken = time + ", " + statusText(arrival)
        Column(Modifier.clearAndSetSemantics { contentDescription = spoken }, horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.background(back, RoundedCornerShape(7.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                Arrangement.spacedBy(3.dp), Alignment.CenterVertically,
            ) {
                if (arrival.isLive) Icon(painterResource(R.drawable.ic_live), null, Modifier.size(9.dp), tint = front)
                Text(time, color = front, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            Text(
                shortStatus(arrival.status),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun shortStatus(status: ArrivalStatus) = stringResource(when (status) {
    ArrivalStatus.SCHEDULED -> R.string.short_planned
    ArrivalStatus.OFF_ROUTE -> R.string.short_off_route
    ArrivalStatus.LATE -> R.string.short_late
    ArrivalStatus.ON_TIME -> R.string.short_on_time
})

/** The lines side by side, the nearest first, each with its next arrival below. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NearestOfLines(lines: List<Arrival>, now: Instant) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    lines.forEach { arrival ->
        val spoken = statusText(arrival)
        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }, Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            LineBadge(arrival.line.number, arrival.line.mode, Modifier.widthIn(min = 64.dp))
            TimePill(arrival, now)
            Text(
                shortStatus(arrival.status), Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A line with its next arrival, and the ones after it below. They open as rows of their own, with their bells. */
@Composable
fun LineArrivals(arrivals: List<Arrival>, now: Instant, stopId: Int, onArrival: (Arrival) -> Unit) {
    val first = arrivals.first()
    val later = arrivals.drop(1).take(MAX_LATER)
    var open by rememberSaveable(first.line.key, first.line.description, stopId) { mutableStateOf(false) }
    Column {
        ArrivalRow(first, now, stopId) { onArrival(first) }
        if (later.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = 48.dp).padding(horizontal = 16.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                LaterTimes(later, now, Modifier.weight(1f).padding(vertical = 4.dp))
                Text(stringResource(if (open) R.string.hide else R.string.details), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            if (open) later.forEach { ArrivalRow(it, now, stopId) { onArrival(it) } }
        }
    }
}

/** The short form shown under a nearby stop. */
@Composable
fun NextArrival(arrival: Arrival, now: Instant, later: List<Arrival> = emptyList()) = Column(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LineBadge(arrival.line.number, arrival.line.mode)
        Column(Modifier.weight(1f)) {
            Text(arrival.line.description, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(statusText(arrival), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TimePill(arrival, now)
    }
    if (later.isNotEmpty()) LaterTimes(later, now, Modifier.align(Alignment.End))
}

/** Says whether live times are available and how old they are. Counts by itself between checks. */
@Composable
fun LiveNote(state: StopArrivals, modifier: Modifier = Modifier, onRefresh: (() -> Unit)? = null) {
    val opened = state.now
    val now by produceState(opened, state) {
        // Follows the time of the data and not the phone's clock directly, so that a stopped screen stays consistent.
        val began = System.nanoTime()
        while (true) {
            value = opened.plusNanos(System.nanoTime() - began)
            delay(1_000)
        }
    }
    val age = state.checkedAt?.let { Duration.between(it, now) }
    val text = when {
        age != null && age <= LIVE_MAX_AGE && state.live != LiveState.CHECKING ->
            if (age.seconds < 5) stringResource(R.string.live_checked_now) else stringResource(R.string.live_checked, age.seconds.toInt() / 5 * 5)
        state.live == LiveState.CHECKING -> stringResource(R.string.live_checking)
        else -> stringResource(R.string.live_unavailable)
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).padding(vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (onRefresh != null) TextButton(onRefresh) { Text(stringResource(R.string.refresh)) }
    }
}

@Composable
fun ArrivalList(state: StopArrivals?, onRefresh: () -> Unit, onArrival: (Arrival) -> Unit) {
    if (state == null) return
    LiveNote(state, Modifier.padding(start = 16.dp, end = 8.dp), onRefresh)
    if (state.arrivals.isEmpty()) Text(stringResource(R.string.no_arrivals), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
    byLine(state.arrivals).forEachIndexed { i, line ->
        if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        key(line.first().line.key, line.first().line.description) { LineArrivals(line, state.now, state.stopId, onArrival) }
    }
}

private const val MAX_LATER = 6
private const val LATER_SHOWN = 3
