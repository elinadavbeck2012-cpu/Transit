package app.transitil.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.alerts.AlertPlan
import app.transitil.data.AppUpdateState
import app.transitil.data.IsraelZone
import app.transitil.data.Place
import app.transitil.data.PlaceIcon
import app.transitil.data.RestDay
import app.transitil.data.SavedPlace
import app.transitil.data.Stop
import app.transitil.data.StopArrivals
import app.transitil.data.TimetableState
import java.time.LocalDate

@Composable
fun HomeScreen(
    timetable: TimetableState,
    nearby: NearbyState,
    arrivals: Map<Int, StopArrivals>,
    updating: Boolean,
    permissionBlocked: Boolean,
    padding: PaddingValues,
    onSearch: () -> Unit,
    onAbout: () -> Unit,
    onStop: (Stop) -> Unit,
    onAskPermission: () -> Unit,
    onAppSettings: () -> Unit,
    onLocationSettings: () -> Unit,
    onDownload: () -> Unit,
    today: LocalDate = LocalDate.now(IsraelZone),
    appUpdate: AppUpdateState = AppUpdateState.None,
    onInstall: () -> Unit = {},
    places: List<SavedPlace> = emptyList(),
    onPlace: (Place) -> Unit = {},
    onNewPlace: (PlaceIcon) -> Unit = {},
    alert: AlertPlan? = null,
    onStopAlert: () -> Unit = {},
    restDay: RestDay? = null,
) {
    LazyColumn(
        Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.home_title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                IconButton(onAbout) { Icon(painterResource(R.drawable.ic_info), stringResource(R.string.about)) }
            }
        }
        item { SearchButton(onSearch) }
        item { PlaceButtons(places, onPlace, onNewPlace) }
        if (alert != null) item { ActiveAlertCard(alert, onStopAlert) }
        if (restDay != null) item { RestDayCard(restDay) }
        if (appUpdate != AppUpdateState.None) item { AppUpdateCard(appUpdate, onInstall) }
        when (timetable) {
            TimetableState.Loading -> item { MessageCard(stringResource(R.string.timetable_loading)) }
            TimetableState.Missing -> item {
                MessageCard(stringResource(R.string.timetable_missing), stringResource(R.string.download), !updating, onDownload)
            }
            is TimetableState.Ready -> {
                if (timetable.db.info.isExpired(today)) item {
                    MessageCard(
                        stringResource(R.string.timetable_expired, timetable.db.info.validTo.display()),
                        stringResource(R.string.download), !updating, onDownload,
                    )
                }
                item { Nearby(nearby, arrivals, permissionBlocked, onStop, onAskPermission, onAppSettings, onLocationSettings) }
            }
        }
    }
}

@Composable
fun SearchButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(R.drawable.ic_search), null)
            Text(stringResource(R.string.search_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Nearby(
    state: NearbyState, arrivals: Map<Int, StopArrivals>, permissionBlocked: Boolean, onStop: (Stop) -> Unit,
    onAskPermission: () -> Unit, onAppSettings: () -> Unit, onLocationSettings: () -> Unit,
) {
    when (state) {
        NearbyState.NeedsPermission ->
            if (permissionBlocked) MessageCard(stringResource(R.string.nearby_permission_settings), stringResource(R.string.open_settings), onAction = onAppSettings)
            else MessageCard(stringResource(R.string.nearby_permission), stringResource(R.string.nearby_permission_button), onAction = onAskPermission)
        NearbyState.LocationOff -> MessageCard(stringResource(R.string.nearby_off), stringResource(R.string.open_settings), onAction = onLocationSettings)
        NearbyState.Locating -> MessageCard(stringResource(R.string.nearby_locating))
        is NearbyState.Found ->
            if (state.stops.isEmpty()) MessageCard(stringResource(R.string.nearby_none))
            else Section(stringResource(R.string.nearby_title)) { NearbyList(state.stops, arrivals, onStop) }
    }
}

@Composable
fun NearbyList(stops: List<NearbyStop>, arrivals: Map<Int, StopArrivals> = emptyMap(), onStop: (Stop) -> Unit) {
    stops.forEachIndexed { i, item ->
        if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        StopRow(item.stop, { onStop(item.stop) }, item.meters, item.lines, arrivals[item.stop.id])
    }
}
