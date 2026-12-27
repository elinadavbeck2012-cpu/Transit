package app.transitil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import app.transitil.data.Line
import app.transitil.data.Stop

sealed interface LineState {
    data object Loading : LineState
    data object Missing : LineState
    data class Found(val line: Line) : LineState
}

@Composable
fun LineScreen(
    state: LineState, dark: Boolean, me: GeoPoint?, padding: PaddingValues,
    onBack: () -> Unit, onStop: (Stop) -> Unit, onAbout: () -> Unit,
) {
    var index by rememberSaveable { mutableIntStateOf(0) }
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
                Box(Modifier.fillMaxWidth().weight(.8f)) {
                    TransitMap(
                        dark, stringResource(R.string.map_label),
                        CameraTarget(direction.path.ifEmpty { points }, 14.0, "line-${direction.routeId}"),
                        Modifier.fillMaxSize(), path = direction.path, pathStops = points, me = me,
                    )
                    MapCredit(onAbout, Modifier.align(Alignment.BottomEnd))
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp)) {
                    item {
                        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
                            Text(stringResource(R.string.line_stops, direction.stops.size), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.line_times_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (direction.path.isEmpty()) Text(stringResource(R.string.line_no_path), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    itemsIndexed(direction.stops) { i, item ->
                        StopOnLine(item.stop, item.minutesFromStart, i == 0, i == direction.stops.lastIndex) { onStop(item.stop) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StopOnLine(stop: Stop, minutes: Int, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).height(IntrinsicSize.Min).padding(horizontal = 16.dp),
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
            Text(stopSubtitle(stop), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(stringResource(R.string.line_minutes, minutes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
