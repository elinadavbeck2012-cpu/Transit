package app.transitil.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import app.transitil.data.LineRef
import app.transitil.data.Place
import app.transitil.data.Stop
import app.transitil.data.StopArrivals

/** The arrivals and lines of one stop. [details] is null for the moment it takes to read them. */
@Composable
fun StopScreen(
    details: StopDetails?, arrivals: StopArrivals?, padding: PaddingValues,
    onBack: () -> Unit, onLine: (LineRef, Int) -> Unit, onRefresh: () -> Unit, onRoute: (Place) -> Unit,
) {
    val stop = details?.stop
    Page(stop?.name.orEmpty(), stop?.let { stopSubtitle(it) }.orEmpty(), padding, onBack, { if (stop != null) StopStar(stop) }) {
        if (stop == null) return@Page
        Button({ onRoute(stop.asPlace()) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.route_here)) }
        Section(null) {
            if (details.lines.isEmpty()) Text(stringResource(R.string.no_lines), Modifier.padding(16.dp))
            else {
                var allLines by rememberSaveable(stop.id) { mutableStateOf(false) }
                Tabs(listOf(R.string.arrivals, R.string.all_lines), if (allLines) 1 else 0) { allLines = it == 1 }
                if (allLines) details.lines.forEach { LineRow(it, stringResource(R.string.towards, it.description)) { onLine(it, stop.id) } }
                else ArrivalList(arrivals?.takeIf { it.stopId == stop.id }, onRefresh) { onLine(it.line, stop.id) }
            }
        }
    }
}

/** The stops around a destination. [stops] is null until they are known. */
@Composable
fun NearPlaceScreen(place: Place, stops: List<NearbyStop>?, padding: PaddingValues, onBack: () -> Unit, onStop: (Stop) -> Unit) =
    Page(stringResource(R.string.stops_near_place), place.name, padding, onBack) {
        if (stops != null) Section(null) {
            if (stops.isEmpty()) Text(stringResource(R.string.nearby_none), Modifier.padding(16.dp))
            else NearbyList(stops) { onStop(it) }
        }
    }

@Composable
private fun Page(
    title: String, subtitle: String, padding: PaddingValues, onBack: () -> Unit, star: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.fillMaxSize().padding(padding)) {
    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
        Column(Modifier.weight(1f)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        star()
    }
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp), content = content,
    )
}
