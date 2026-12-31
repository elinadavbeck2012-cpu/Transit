package app.transitil.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.transitil.BuildConfig
import app.transitil.R
import app.transitil.TransitApp
import app.transitil.alerts.AlertSettings
import app.transitil.data.AppCheck
import app.transitil.data.AppUpdateState
import app.transitil.data.IsraelZone
import app.transitil.data.TimetableState
import app.transitil.data.UpdateResult
import java.time.Instant

@Composable
fun AboutScreen(
    timetable: TimetableState, updating: Boolean, result: UpdateResult?,
    appUpdate: AppUpdateState, appCheck: AppCheck?, appChecking: Boolean, padding: PaddingValues,
    onBack: () -> Unit, onUpdate: () -> Unit, onCheckApp: () -> Unit, onInstall: () -> Unit, onLink: (String) -> Unit,
    alerts: AlertSettings = AlertSettings(), onAlerts: (AlertSettings) -> Unit = {}, onAlertSound: () -> Unit = {}, onTryAlert: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().padding(padding)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
            Text(stringResource(R.string.about), Modifier.padding(horizontal = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            AlertSettingsSection(alerts, onAlerts, onAlertSound, onTryAlert)
            Section(stringResource(R.string.about_timetable)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val info = (timetable as? TimetableState.Ready)?.db?.info
                    if (info == null) Text(stringResource(R.string.timetable_missing))
                    else {
                        Text(stringResource(R.string.about_valid, info.validTo.display()), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.about_built, Instant.parse(info.builtAt).atZone(IsraelZone).toLocalDate().display()),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onUpdate, Modifier.padding(top = 6.dp).heightIn(min = 48.dp), enabled = !updating) {
                        Text(stringResource(if (updating) R.string.about_updating else R.string.about_update))
                    }
                    if (result != null && !updating) Text(
                        stringResource(
                            when (result) {
                                UpdateResult.UPDATED -> R.string.about_updated
                                UpdateResult.UP_TO_DATE -> R.string.about_up_to_date
                                UpdateResult.UNAVAILABLE -> R.string.about_unavailable
                                UpdateResult.NEEDS_NEW_APP -> R.string.about_needs_app
                            },
                        ),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            Section(stringResource(R.string.about_app)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.about_version, isolate(BuildConfig.VERSION_NAME)), style = MaterialTheme.typography.titleMedium)
                    if (appUpdate == AppUpdateState.None) {
                        Button(onCheckApp, Modifier.padding(top = 6.dp).heightIn(min = 48.dp), enabled = !appChecking) {
                            Text(stringResource(if (appChecking) R.string.about_updating else R.string.app_check))
                        }
                        if (appCheck != null && !appChecking) Text(
                            stringResource(if (appCheck == AppCheck.UNAVAILABLE) R.string.app_check_failed else R.string.app_latest),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            }
            AppUpdateCard(appUpdate, onInstall)
            Section(stringResource(R.string.about_sources)) {
                Link(stringResource(R.string.about_source_gtfs), "https://www.gov.il/he/pages/gtfs_general_transit_feed_specifications", onLink)
                Link(stringResource(R.string.about_source_live), "https://github.com/benyaming/israel-public-transport-api", onLink)
                Link(stringResource(R.string.about_source_places), "https://transitous.org/sources/", onLink)
                Link(stringResource(R.string.about_source_map), "https://openfreemap.org/", onLink)
                Link(stringResource(R.string.about_source_osm), "https://www.openstreetmap.org/copyright", onLink)
                Link(stringResource(R.string.about_source_streets), "https://docs.overturemaps.org/attribution/", onLink)
                Link(stringResource(R.string.about_source_icons), "https://lucide.dev/license", onLink)
                Link(stringResource(R.string.about_source_code), TransitApp.REPOSITORY, onLink)
            }
            Section(stringResource(R.string.about_privacy)) { Text(stringResource(R.string.about_privacy_text), Modifier.padding(16.dp)) }
        }
    }
}

@Composable
private fun Link(text: String, url: String, onLink: (String) -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button) { onLink(url) }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) { Text(text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyLarge) }
