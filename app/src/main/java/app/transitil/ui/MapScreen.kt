package app.transitil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.data.GeoPoint
import app.transitil.data.LineRef
import app.transitil.data.Place
import app.transitil.data.Stop
import app.transitil.data.StopArrivals

@Composable
fun MapScreen(
    dark: Boolean,
    stopsGeoJson: String?,
    target: MapTarget?,
    details: StopDetails?,
    arrivals: StopArrivals?,
    nearPlace: List<NearbyStop>?,
    me: GeoPoint?,
    padding: PaddingValues,
    onSearch: () -> Unit,
    onStop: (Int) -> Unit,
    onLine: (LineRef, Int?) -> Unit,
    onRefresh: () -> Unit,
    onClosePanel: () -> Unit,
    onLocate: () -> Unit,
    onAbout: () -> Unit,
    onRoute: (Place) -> Unit = {},
    onPoint: (GeoPoint) -> Unit = {},
) {
    var locateTaps by rememberSaveable { mutableIntStateOf(0) }
    var offline by rememberSaveable { mutableStateOf(false) }
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    val stop = (target as? MapTarget.AtStop)?.let { t -> details?.takeIf { it.stop.id == t.stopId || it.members.contains(t.stopId) } }
    val place = (target as? MapTarget.AtPlace)?.place
    val camera = when {
        stop != null -> CameraTarget(listOf(stop.stop.point), 16.0, "stop-${stop.stop.id}")
        place != null -> CameraTarget(listOf(place.point), 15.5, "place-${place.point}")
        me != null -> CameraTarget(listOf(me), 15.5, "me-$locateTaps")
        else -> null
    }
    Column(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
        Box(Modifier.weight(1f)) {
            TransitMap(
                dark, stringResource(R.string.map_label), camera, Modifier.fillMaxSize(),
                stopsGeoJson = stopsGeoJson, pin = place?.point ?: stop?.stop?.point, me = me, attempt = attempt, onStop = onStop, onLongPress = onPoint, onLoadFailed = { offline = it },
            )
            Column(
                Modifier.padding(top = padding.calculateTopPadding()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchButton(onSearch)
                if (offline) Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.map_offline), Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
                        TextButton({ offline = false; attempt++ }) { Text(stringResource(R.string.retry)) }
                    }
                }
            }
            FloatingActionButton(
                { onClosePanel(); locateTaps++; onLocate() },
                Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 40.dp),
            ) { Icon(painterResource(R.drawable.ic_locate), stringResource(R.string.my_location)) }
            MapCredit(onAbout, Modifier.align(Alignment.BottomEnd))
        }
        when {
            stop != null -> Panel(stop.stop.name, stopSubtitle(stop.stop), onClosePanel, { onRoute(stop.stop.asPlace()) }, { StopStar(stop.stop) }) {
                if (stop.lines.isEmpty()) Text(stringResource(R.string.no_lines), Modifier.padding(16.dp))
                else {
                    var allLines by rememberSaveable(stop.stop.id) { mutableStateOf(false) }
                    Tabs(listOf(R.string.arrivals, R.string.all_lines), if (allLines) 1 else 0) { allLines = it == 1 }
                    if (allLines) stop.lines.forEach { LineRow(it, stringResource(R.string.towards, it.description)) { onLine(it, stop.stop.id) } }
                    else ArrivalList(arrivals?.takeIf { it.stopId == stop.stop.id }, onRefresh) { onLine(it.line, stop.stop.id) }
                }
            }
            place != null -> Panel(place.name, place.area, onClosePanel, { onRoute(place) }) {
                PanelLabel(stringResource(R.string.stops_near_place))
                when {
                    nearPlace == null -> Unit
                    nearPlace.isEmpty() -> Text(stringResource(R.string.nearby_none), Modifier.padding(16.dp))
                    else -> NearbyList(nearPlace) { s: Stop -> onStop(s.id) }
                }
            }
        }
    }
}

@Composable
private fun PanelLabel(text: String) = Text(
    text, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun Panel(title: String, subtitle: String, onClose: () -> Unit, onRoute: () -> Unit, star: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                star()
                Button(onRoute) { Text(stringResource(R.string.route_here)) }
                IconButton(onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.close)) }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) { content() }
        }
    }
}

/** The map licences require this credit to stay visible. */
@Composable
fun MapCredit(onClick: () -> Unit, modifier: Modifier = Modifier) = Text(
    "\u2066" + stringResource(R.string.map_credit) + "\u2069",
    modifier.background(MaterialTheme.colorScheme.background.copy(alpha = .8f)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
    // Keeps its size with large text, so that it does not cover the map's buttons.
    style = MaterialTheme.typography.labelSmall, fontSize = with(LocalDensity.current) { 12.dp.toSp() },
)
