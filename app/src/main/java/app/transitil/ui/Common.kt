package app.transitil.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.data.byLine
import app.transitil.data.AppUpdateState
import app.transitil.data.LineRef
import app.transitil.data.Mode
import app.transitil.data.Stop
import app.transitil.data.StopArrivals
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Keeps a number or time from being reordered inside Hebrew text. */
fun isolate(text: String) = "\u2068$text\u2069"

fun LocalDate.display(): String = isolate(format(DateTimeFormatter.ofPattern("d.M.yyyy")))

@Composable
fun distanceText(meters: Int): String =
    if (meters < 1000) stringResource(R.string.meters, (meters + 5) / 10 * 10)
    else stringResource(R.string.kilometers, String.format(Locale.ROOT, "%.1f", meters / 1000.0))

@DrawableRes
fun Mode.icon() = when (this) {
    Mode.BUS -> R.drawable.ic_bus
    Mode.RAIL -> R.drawable.ic_train
    Mode.TRAM -> R.drawable.ic_tram
    Mode.CABLE -> R.drawable.ic_cable
}

@Composable
fun Mode.label() = stringResource(
    when (this) {
        Mode.BUS -> R.string.mode_bus
        Mode.RAIL -> R.string.mode_rail
        Mode.TRAM -> R.string.mode_tram
        Mode.CABLE -> R.string.mode_cable
    },
)

@Composable
fun lineLabel(number: String, mode: Mode) = if (number.isEmpty()) mode.label() else number

@Composable
fun LineBadge(number: String, mode: Mode, modifier: Modifier = Modifier) {
    val spoken = if (number.isEmpty()) mode.label() else stringResource(R.string.line_number, number)
    Row(
        modifier
            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(9.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp)
            .widthIn(min = 28.dp)
            .clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(isolate(lineLabel(number, mode)), color = MaterialTheme.colorScheme.onPrimary,
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 1)
    }
}

@Composable
fun Section(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (title != null) Text(
            title, Modifier.padding(start = 4.dp, bottom = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
fun MessageCard(text: String, action: String? = null, enabled: Boolean = true, onAction: () -> Unit = {}) {
    Section(null) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            if (action != null) Button(onAction, Modifier.heightIn(min = 48.dp), enabled = enabled) { Text(action) }
        }
    }
}

@Composable
fun AppUpdateCard(state: AppUpdateState, onInstall: () -> Unit) {
    val again = stringResource(R.string.retry)
    when (state) {
        AppUpdateState.None -> Unit
        is AppUpdateState.Available -> MessageCard(
            stringResource(R.string.app_available, isolate(state.release.name), (state.release.size / 1_000_000).toInt().coerceAtLeast(1)),
            stringResource(R.string.app_install), onAction = onInstall,
        )
        is AppUpdateState.Downloading -> MessageCard(stringResource(R.string.app_downloading, state.percent))
        is AppUpdateState.Installing -> MessageCard(stringResource(R.string.app_installing), again, onAction = onInstall)
        is AppUpdateState.Failed -> MessageCard(stringResource(R.string.app_failed), again, onAction = onInstall)
    }
}

@Composable
fun stopSubtitle(stop: Stop): String = listOfNotNull(
    stop.city.ifEmpty { null },
    stop.code?.let { stringResource(R.string.stop_code, isolate(it.toString())) },
    stop.platform.ifEmpty { null }?.let { stringResource(R.string.platform, isolate(it)) },
).joinToString(" · ")

/** A row of choices of which exactly one is on. */
@Composable
fun Tabs(labels: List<Int>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) = Row(
    modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    labels.forEachIndexed { i, label -> FilterChip(i == selected, { onSelect(i) }, { Text(stringResource(label)) }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StopRow(stop: Stop, onClick: () -> Unit, meters: Int? = null, lines: List<LineRef> = emptyList(), arrivals: StopArrivals? = null) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(stop.mode.icon()), stop.mode.label(), Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(stop.name, style = MaterialTheme.typography.titleMedium)
                Text(stopSubtitle(stop), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (meters != null) Text(distanceText(meters), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            StopStar(stop)
        }
        val numbers = lines.map { it.number to it.mode }.distinct()
        if (arrivals != null && arrivals.arrivals.isNotEmpty()) {
            Column(Modifier.padding(start = 36.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                byLine(arrivals.arrivals).take(3).forEach { NextArrival(it.first(), arrivals.now, it.drop(1)) }
                LiveNote(arrivals)
            }
        } else if (numbers.isNotEmpty()) FlowRow(
            Modifier.padding(start = 36.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            numbers.take(MAX_BADGES).forEach { (n, m) -> LineBadge(n, m) }
            if (numbers.size > MAX_BADGES) Text(isolate("+${numbers.size - MAX_BADGES}"), Modifier.padding(4.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private const val MAX_BADGES = 8

@Composable
fun LineRow(line: LineRef, description: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LineBadge(line.number, line.mode)
        Column(Modifier.weight(1f)) {
            Text(description, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(line.agency, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LineStar(line)
    }
}
