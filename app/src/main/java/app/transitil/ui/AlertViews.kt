package app.transitil.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.alerts.AlertPlan
import app.transitil.alerts.AlertSettings
import app.transitil.data.Arrival
import app.transitil.data.Itinerary
import app.transitil.data.RestDay
import java.time.Instant

/** [plan] is what is on now. A tap on something that is on turns it off. */
class AlertButtons(val plan: AlertPlan?, val onArrival: (Arrival, Int) -> Unit, val onTrip: (Itinerary) -> Unit)

val LocalAlerts = staticCompositionLocalOf<AlertButtons?> { null }

fun AlertPlan?.isFor(arrival: Arrival, stopId: Int): Boolean {
    val ride = this?.rides?.singleOrNull()?.takeIf { it.alight == null } ?: return false
    return ride.board.id == stopId && ride.tripStart == arrival.tripStart && ride.line.routeId == arrival.line.routeId
}

fun AlertPlan?.isFor(trip: Itinerary): Boolean {
    val first = trip.rides.firstOrNull() ?: return false
    return this?.rides?.size == trip.rides.size && rides.first().alight != null &&
        rides.zip(trip.rides).all { (a, b) -> a.tripStart == b.tripStart && a.line.routeId == b.line.routeId } && rides.first().board.id == first.from.id
}

@Composable
fun ArrivalBell(arrival: Arrival, stopId: Int) {
    val alerts = LocalAlerts.current ?: return
    val on = alerts.plan.isFor(arrival, stopId)
    val name = if (arrival.line.number.isEmpty()) arrival.line.description else stringResource(R.string.line_number, arrival.line.number)
    IconToggleButton(on, { alerts.onArrival(arrival, stopId) }) {
        Icon(
            painterResource(if (on) R.drawable.ic_bell_filled else R.drawable.ic_bell), stringResource(if (on) R.string.bell_off else R.string.bell_on, name),
            tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun TripAlertButton(trip: Itinerary, now: Instant) {
    val alerts = LocalAlerts.current ?: return
    val on = alerts.plan.isFor(trip)
    if (trip.rides.isEmpty() || !on && trip.rides.last().end < now) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (on) OutlinedButton({ alerts.onTrip(trip) }, Modifier.heightIn(min = 48.dp)) { BellText(R.drawable.ic_bell_filled, R.string.trip_alerts_off) }
        else Button({ alerts.onTrip(trip) }, Modifier.heightIn(min = 48.dp)) { BellText(R.drawable.ic_bell, R.string.trip_alerts_on) }
        Text(stringResource(R.string.trip_alerts_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BellText(icon: Int, text: Int) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Icon(painterResource(icon), null)
    Text(stringResource(text))
}

/** On the home screen, so that what was turned on can always be found and turned off. */
@Composable
fun ActiveAlertCard(plan: AlertPlan, onStop: () -> Unit) {
    val ride = plan.rides.first()
    val line = if (ride.line.number.isEmpty()) stringResource(R.string.alert_train) else stringResource(R.string.line_number, isolate(ride.line.number))
    Section(null) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_bell_filled), null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.alerts_on), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.alerts_on_text, line, ride.board.name, ride.board.time.clock()),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onStop) { Text(stringResource(R.string.alerts_stop)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertSettingsSection(settings: AlertSettings, onChange: (AlertSettings) -> Unit, onSound: () -> Unit, onTry: () -> Unit) =
    Section(stringResource(R.string.alerts)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.alert_lead), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 5, 10, 15).forEach { n ->
                    FilterChip(settings.leadMinutes == n, { onChange(settings.copy(leadMinutes = n)) }, { Text(stringResource(R.string.line_minutes, n)) })
                }
            }
            Text(stringResource(R.string.alert_stops), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..3).forEach { n ->
                    FilterChip(settings.stopsBefore == n, { onChange(settings.copy(stopsBefore = n)) }, {
                        Text(if (n == 1) stringResource(R.string.one_stop) else stringResource(R.string.many_stops, n))
                    })
                }
            }
            Text(stringResource(R.string.alert_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onTry) { Text(stringResource(R.string.alert_try_button)) }
                TextButton(onSound) { Text(stringResource(R.string.alert_sound)) }
            }
        }
    }

@Composable
fun RestDayCard(day: RestDay) = MessageCard(
    stringResource(
        when (day) {
            RestDay.SHABBAT_EVE -> R.string.rest_shabbat_eve
            RestDay.SHABBAT -> R.string.rest_shabbat
            RestDay.HOLIDAY_EVE -> R.string.rest_holiday_eve
            RestDay.HOLIDAY -> R.string.rest_holiday
        },
    ),
)
