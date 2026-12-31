package app.transitil.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import app.transitil.data.LineRef
import app.transitil.data.Mode
import app.transitil.data.Place
import app.transitil.data.SavedLine
import app.transitil.data.SavedPlace
import app.transitil.data.SavedStop
import app.transitil.data.Stop
import app.transitil.data.StopArrivals

@Composable
fun FavoritesScreen(
    /** Null for the moment it takes to read them. */
    state: FavoritesState?, arrivals: Map<Int, StopArrivals>, padding: PaddingValues,
    onStop: (Stop) -> Unit, onLine: (LineRef) -> Unit, onSearch: () -> Unit,
    places: List<SavedPlace> = emptyList(), onPlace: (Place) -> Unit = {}, onEditPlace: (SavedPlace) -> Unit = {}, onNewPlace: () -> Unit = {},
    /** True moves the place down, so that it comes later. */
    onMovePlace: (SavedPlace, Boolean) -> Unit = { _, _ -> },
) {
    var ordering by rememberSaveable { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { Text(stringResource(R.string.favorites), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium) }
        if (state == null) return@LazyColumn
        if (places.isNotEmpty()) item {
            Section(stringResource(R.string.places)) {
                places.forEachIndexed { i, place ->
                    if (i > 0) Divider()
                    if (ordering && places.size > 1) SavedPlaceRow(place, {}) {
                        IconButton({ onMovePlace(place, false) }, enabled = i > 0) { Icon(painterResource(R.drawable.ic_up), stringResource(R.string.move_up, place.name)) }
                        IconButton({ onMovePlace(place, true) }, enabled = i < places.lastIndex) { Icon(painterResource(R.drawable.ic_down), stringResource(R.string.move_down, place.name)) }
                    } else SavedPlaceRow(place, { onPlace(place.asPlace()) }) {
                        IconButton({ onEditPlace(place) }) { Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.edit_place, place.name)) }
                    }
                }
            }
        }
        item {
            Row {
                TextButton(onNewPlace) { Text(stringResource(R.string.add_place)) }
                if (places.size > 1) TextButton({ ordering = !ordering }) { Text(stringResource(if (ordering) R.string.order_done else R.string.order_places)) }
            }
        }
        if (state.stops.isEmpty() && state.lines.isEmpty()) item {
            MessageCard(stringResource(R.string.favorites_empty), stringResource(R.string.favorites_search), onAction = onSearch)
        }
        if (state.stops.isNotEmpty()) item {
            Section(stringResource(R.string.search_stops)) {
                state.stops.forEachIndexed { i, item ->
                    if (i > 0) Divider()
                    val details = item.details
                    if (details != null) StopRow(details.stop, { onStop(details.stop) }, lines = details.lines, arrivals = arrivals[details.stop.id])
                    else Gone(item.saved.name, state.matched) { StopStar(item.saved.asStop()) }
                }
            }
        }
        if (state.lines.isNotEmpty()) item {
            Section(stringResource(R.string.search_lines)) {
                state.lines.forEachIndexed { i, item ->
                    if (i > 0) Divider()
                    val line = item.line
                    if (line != null) LineRow(line, line.description) { onLine(line) }
                    else Gone(lineLabel(item.saved.number, item.saved.mode) + " · " + item.saved.description, state.matched) { LineStar(item.saved.asLine()) }
                }
            }
        }
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

/** A favourite that cannot be opened now. It stays until the user removes it. */
@Composable
private fun Gone(name: String, matched: Boolean, star: @Composable () -> Unit) = Row(
    Modifier.heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(name, style = MaterialTheme.typography.titleMedium)
        if (matched) Text(stringResource(R.string.favorite_gone), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    star()
}

private fun SavedStop.asStop() = Stop(id, code, name, city, "", GeoPoint(0.0, 0.0), Mode.BUS)
private fun SavedLine.asLine() = LineRef(-1, number, mode, agency, description, key)
