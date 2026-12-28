package app.transitil.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.data.Arrival
import app.transitil.data.GeoPoint
import app.transitil.data.LineRef
import app.transitil.data.SearchText
import app.transitil.data.Stop
import app.transitil.data.StopArrivals

/** Leaves the trains and goes back to the rest of the app. */
@Composable
fun ExitTrains(onExit: () -> Unit) = OutlinedButton(onExit) {
    Icon(painterResource(R.drawable.ic_close), null, Modifier.padding(end = 6.dp).size(18.dp))
    Text(stringResource(R.string.trains_exit))
}

/** [origin] is the station nearest to the user until they choose another. [chosen] tells which of the two it is. */
data class TrainsState(val origin: Stop? = null, val chosen: Boolean = false, val destination: Stop? = null, val stations: List<Stop> = emptyList())

@Composable
fun TrainsScreen(
    state: TrainsState, arrivals: StopArrivals?, saved: List<Stop>, me: GeoPoint?, padding: PaddingValues,
    savedLines: List<LineRef>, onLine: (LineRef) -> Unit, onExit: () -> Unit, onPickFrom: () -> Unit, onPickTo: () -> Unit, onSwap: () -> Unit, onSearch: () -> Unit,
    onStation: (Stop) -> Unit, onTrain: (Arrival) -> Unit, onRefresh: () -> Unit,
) = LazyColumn(
    Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.trains), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            ExitTrains(onExit)
        }
    }
    item {
        Section(null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    StationField(R.string.route_from, state.origin?.name ?: stringResource(R.string.station_choose), onPickFrom,
                        if (state.origin != null && !state.chosen) stringResource(R.string.station_nearest) else null)
                    HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    StationField(R.string.route_to, state.destination?.name ?: stringResource(R.string.station_choose), onPickTo)
                }
                if (state.origin != null && state.destination != null) IconButton(onSwap) {
                    Icon(painterResource(R.drawable.ic_swap), stringResource(R.string.route_swap))
                }
            }
            Button(
                onSearch, Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp),
                enabled = state.origin != null && state.destination != null && state.origin.id != state.destination.id,
            ) { Text(stringResource(R.string.trains_search)) }
        }
    }
    if (state.origin != null) item {
        Section(stringResource(R.string.trains_from, state.origin.name)) {
            ArrivalList(arrivals?.takeIf { it.stopId == state.origin.id }, onRefresh, onTrain)
        }
    }
    val others = saved.filter { it.id != state.origin?.id }
    if (others.isNotEmpty()) item { Stations(R.string.stations_saved, others, me, onStation) }
    if (savedLines.isNotEmpty()) item {
        Section(stringResource(R.string.trains_saved)) { savedLines.forEach { line -> LineRow(line, line.description) { onLine(line) } } }
    }
    val near = if (me == null) emptyList() else state.stations.sortedBy { it.point.metersTo(me) }.take(5).filter { s -> s.id != state.origin?.id && others.none { it.id == s.id } }
    if (near.isNotEmpty()) item { Stations(R.string.stations_near, near, me, onStation) }
}

@Composable
private fun StationField(label: Int, name: String, onClick: () -> Unit, note: String? = null) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
) {
    Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(name, style = MaterialTheme.typography.titleMedium)
    if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Stations(title: Int, list: List<Stop>, me: GeoPoint?, onStation: (Stop) -> Unit) = Section(stringResource(title)) {
    list.forEach { stop -> StopRow(stop, { onStation(stop) }, me?.let { stop.point.metersTo(it).toInt() }) }
}

/** All the stations, the nearest first. Typing narrows the list. */
@Composable
fun StationPicker(title: Int, stations: List<Stop>, me: GeoPoint?, padding: PaddingValues, onBack: () -> Unit, onStation: (Stop) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val words = SearchText.tokens(text)
    val found = stations.filter { s -> SearchText.tokens(s.name).let { name -> words.all { w -> name.any { it.startsWith(w) } } } }
        .let { list -> if (me == null) list.sortedBy { it.name } else list.sortedBy { it.point.metersTo(me) } }
    Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
            Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        }
        TextField(
            text, { text = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text(stringResource(R.string.station_hint)) }, singleLine = true, shape = RoundedCornerShape(16.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
            if (found.isEmpty()) item { Text(stringResource(R.string.station_none), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
            items(found, key = { it.id }) { stop -> StopRow(stop, { onStation(stop) }, me?.let { stop.point.metersTo(it).toInt() }) }
        }
    }
}
