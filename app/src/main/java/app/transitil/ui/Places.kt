package app.transitil.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.data.Place
import app.transitil.data.PlaceIcon
import app.transitil.data.SavedPlace

fun PlaceIcon.drawable() = when (this) {
    PlaceIcon.HOME -> R.drawable.ic_home
    PlaceIcon.SCHOOL -> R.drawable.ic_school
    PlaceIcon.WORK -> R.drawable.ic_work
    PlaceIcon.STAR -> R.drawable.ic_star
    PlaceIcon.HEART -> R.drawable.ic_place_heart
    PlaceIcon.PEOPLE -> R.drawable.ic_place_people
    PlaceIcon.FAMILY -> R.drawable.ic_place_family
    PlaceIcon.MALL -> R.drawable.ic_place_mall
    PlaceIcon.SHOP -> R.drawable.ic_place_shop
    PlaceIcon.FOOD -> R.drawable.ic_place_food
    PlaceIcon.CAFE -> R.drawable.ic_place_cafe
    PlaceIcon.BASKETBALL -> R.drawable.ic_place_basketball
    PlaceIcon.GYM -> R.drawable.ic_place_gym
    PlaceIcon.SPORT -> R.drawable.ic_place_sport
    PlaceIcon.POOL -> R.drawable.ic_place_pool
    PlaceIcon.MUSIC -> R.drawable.ic_place_music
    PlaceIcon.ART -> R.drawable.ic_place_art
    PlaceIcon.GAME -> R.drawable.ic_place_game
    PlaceIcon.MOVIE -> R.drawable.ic_place_movie
    PlaceIcon.BOOK -> R.drawable.ic_place_book
    PlaceIcon.SYNAGOGUE -> R.drawable.ic_place_synagogue
    PlaceIcon.CAMP -> R.drawable.ic_place_camp
    PlaceIcon.HEALTH -> R.drawable.ic_place_health
    PlaceIcon.PARK -> R.drawable.ic_place_park
    PlaceIcon.BEACH -> R.drawable.ic_place_beach
    PlaceIcon.PET -> R.drawable.ic_place_pet
    PlaceIcon.OFFICE -> R.drawable.ic_place_office
    PlaceIcon.BANK -> R.drawable.ic_place_bank
    PlaceIcon.HAIR -> R.drawable.ic_place_hair
    PlaceIcon.PLANE -> R.drawable.ic_place_plane
    PlaceIcon.GIFT -> R.drawable.ic_place_gift
}

fun PlaceIcon.label() = when (this) {
    PlaceIcon.HOME -> R.string.place_home
    PlaceIcon.SCHOOL -> R.string.place_school
    PlaceIcon.WORK -> R.string.place_work
    PlaceIcon.STAR -> R.string.place_other
    PlaceIcon.HEART -> R.string.place_heart
    PlaceIcon.PEOPLE -> R.string.place_people
    PlaceIcon.FAMILY -> R.string.place_family
    PlaceIcon.MALL -> R.string.place_mall
    PlaceIcon.SHOP -> R.string.place_shop
    PlaceIcon.FOOD -> R.string.place_food
    PlaceIcon.CAFE -> R.string.place_cafe
    PlaceIcon.BASKETBALL -> R.string.place_basketball
    PlaceIcon.GYM -> R.string.place_gym
    PlaceIcon.SPORT -> R.string.place_sport
    PlaceIcon.POOL -> R.string.place_pool
    PlaceIcon.MUSIC -> R.string.place_music
    PlaceIcon.ART -> R.string.place_art
    PlaceIcon.GAME -> R.string.place_game
    PlaceIcon.MOVIE -> R.string.place_movie
    PlaceIcon.BOOK -> R.string.place_book
    PlaceIcon.SYNAGOGUE -> R.string.place_synagogue
    PlaceIcon.CAMP -> R.string.place_camp
    PlaceIcon.HEALTH -> R.string.place_health
    PlaceIcon.PARK -> R.string.place_park
    PlaceIcon.BEACH -> R.string.place_beach
    PlaceIcon.PET -> R.string.place_pet
    PlaceIcon.OFFICE -> R.string.place_office
    PlaceIcon.BANK -> R.string.place_bank
    PlaceIcon.HAIR -> R.string.place_hair
    PlaceIcon.PLANE -> R.string.place_plane
    PlaceIcon.GIFT -> R.string.place_gift
}

/** One tap from the home screen to a route. */
@Composable
fun PlaceButtons(places: List<SavedPlace>, onPlace: (Place) -> Unit, onNew: (PlaceIcon) -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    places.forEach { PlaceButton(it.icon.drawable(), it.name) { onPlace(it.asPlace()) } }
    if (places.none { it.icon == PlaceIcon.HOME }) PlaceButton(R.drawable.ic_home, stringResource(R.string.add_home)) { onNew(PlaceIcon.HOME) }
    PlaceButton(R.drawable.ic_add, stringResource(R.string.add_place)) { onNew(if (places.none { it.icon == PlaceIcon.SCHOOL }) PlaceIcon.SCHOOL else PlaceIcon.STAR) }
}

@Composable
private fun PlaceButton(icon: Int, name: String, onClick: () -> Unit) = Surface(
    onClick, Modifier.semantics { role = Role.Button }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
        Text(name, Modifier.widthIn(max = 220.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SavedPlaceRow(place: SavedPlace, onClick: () -> Unit, end: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Icon(painterResource(place.icon.drawable()), null, tint = MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f)) {
        Text(place.name, style = MaterialTheme.typography.titleMedium)
        Text(listOf(place.address, place.area).filter { it.isNotEmpty() }.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    end()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaceScreen(
    draft: PlaceDraft, padding: PaddingValues, onChange: (PlaceDraft) -> Unit, onAddress: () -> Unit,
    onBack: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit,
) = Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
        Text(stringResource(R.string.place_title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        if (draft.id != 0) TextButton(onDelete) { Text(stringResource(R.string.delete_place)) }
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // The names of the icons, because most places are one of them.
        val names = PlaceIcon.entries.associateWith { stringResource(it.label()) }
        OutlinedTextField(
            draft.name, { onChange(draft.copy(name = it.take(30))) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.place_name)) }, singleLine = true, shape = RoundedCornerShape(14.dp),
        )
        Section(null) {
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onAddress).heightIn(min = 56.dp).padding(16.dp)) {
                Text(stringResource(R.string.place_address), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val at = draft.address
                Text(
                    if (at == null) stringResource(R.string.place_choose) else listOf(at.name, at.area).filter { it.isNotEmpty() }.distinct().joinToString(", "),
                    style = MaterialTheme.typography.titleMedium, color = if (at == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Text(stringResource(R.string.place_icon, names.getValue(draft.icon)), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaceIcon.entries.forEach { icon ->
                val chosen = icon == draft.icon
                Surface(
                    shape = RoundedCornerShape(14.dp), color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).selectable(chosen, role = Role.RadioButton) {
                        val own = draft.name.isNotBlank() && draft.name !in names.values
                        onChange(draft.copy(icon = icon, name = if (own) draft.name else if (icon == PlaceIcon.STAR) "" else names.getValue(icon)))
                    },
                ) { Icon(painterResource(icon.drawable()), names.getValue(icon), Modifier.padding(14.dp)) }
            }
        }
        Text(stringResource(R.string.place_private), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // Always in view, below all the icons.
    Button(onSave, Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 52.dp), enabled = draft.complete) { Text(stringResource(R.string.save)) }
}
