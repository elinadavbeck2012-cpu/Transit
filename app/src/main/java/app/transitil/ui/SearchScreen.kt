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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.transitil.R
import app.transitil.data.LineRef
import app.transitil.data.Place
import app.transitil.data.RecentPlace
import app.transitil.data.SavedPlace
import app.transitil.data.Stop

@Composable
fun SearchScreen(
    query: String,
    results: SearchResults,
    padding: PaddingValues,
    onQuery: (String) -> Unit,
    onBack: () -> Unit,
    onLine: (LineRef) -> Unit,
    onStop: (Stop) -> Unit,
    onPlace: (Place) -> Unit,
    onRetry: () -> Unit,
    /** True when choosing where a route starts or ends, where a line is no answer. */
    picking: Boolean = false,
    /** Offers the current location when not null. */
    onMyLocation: (() -> Unit)? = null,
    saved: List<SavedPlace> = emptyList(),
    recent: List<RecentPlace> = emptyList(),
    onClearRecent: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // The field keeps its own text: a value that travels through a flow can drop fast typing.
    var field by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
            TextField(
                field, { field = it; onQuery(it.text) },
                Modifier.weight(1f).focusRequester(focus),
                placeholder = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                trailingIcon = {
                    if (field.text.isNotEmpty()) IconButton({ field = TextFieldValue(""); onQuery("") }) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear))
                    }
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        }
        val list = rememberLazyListState()
        LaunchedEffect(query) { list.scrollToItem(0) }
        LazyColumn(
            Modifier.fillMaxSize(), list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (query.isBlank()) {
                if (onMyLocation != null) item { Section(null) { PlaceRow(R.drawable.ic_locate, stringResource(R.string.my_place), "", onMyLocation) } }
                if (saved.isNotEmpty()) item {
                    Section(stringResource(R.string.places)) { saved.forEach { place -> SavedPlaceRow(place, { onPlace(place.asPlace()) }) } }
                }
                if (recent.isNotEmpty()) item {
                    Section(stringResource(R.string.recent)) {
                        recent.forEach { place -> PlaceRow(R.drawable.ic_recent, place.name, place.area) { onPlace(place.asPlace()) } }
                        TextButton(onClearRecent) { Text(stringResource(R.string.clear_recent)) }
                    }
                }
                if (!picking) item { Hint(stringResource(R.string.search_start)) }
                return@LazyColumn
            }
            if (results.lines.isNotEmpty() && !picking) item {
                Section(stringResource(R.string.search_lines)) { results.lines.forEach { LineRow(it, it.description) { onLine(it) } } }
            }
            // The keyboard covers half the screen, and the start of both lists must fit above it.
            val alone = results.placesStatus != PlacesStatus.LOADING && (results.places.isEmpty() || results.stops.isEmpty())
            val addressesFirst = results.house != null || results.addressesFirst
            fun stops() {
                if (results.stops.isNotEmpty()) item {
                    Section(stringResource(R.string.search_stops)) { Expandable(results.stops, if (alone) 8 else 2, query) { StopRow(it, { onStop(it) }) } }
                }
            }
            if (!addressesFirst) stops()
            if (results.places.isNotEmpty()) item {
                Section(stringResource(R.string.search_places)) { Expandable(results.places, if (alone || results.house != null) 8 else 2, query) { PlaceRow(R.drawable.ic_pin, it.name, it.area) { onPlace(it) } } }
            }
            if (addressesFirst) stops()
            when (results.placesStatus) {
                PlacesStatus.LOADING -> item {
                    Hint(stringResource(if (results.house != null) R.string.search_house_loading else R.string.search_places_loading))
                }
                PlacesStatus.UNAVAILABLE -> item {
                    MessageCard(stringResource(R.string.search_places_offline), stringResource(R.string.retry), onAction = onRetry)
                }
                else -> Unit
            }
            // Before the first answer there is nothing to show, and an empty screen looks broken.
            if (results.query.isEmpty()) item { Hint(stringResource(R.string.search_working)) }
            if (results.isEmpty) item { Hint(stringResource(R.string.search_empty)) }
        }
    }
}

/** The first few, and a button that opens the rest below them. Typing on closes the list again. */
@Composable
private fun <T> Expandable(list: List<T>, few: Int, query: String, row: @Composable (T) -> Unit) {
    var open by rememberSaveable(query) { mutableStateOf(false) }
    // One hidden row is not worth a button.
    val all = open || list.size <= few + 1
    (if (all) list else list.take(few)).forEach { row(it) }
    if (list.size > few + 1) TextButton({ open = !open }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(if (open) stringResource(R.string.show_less) else stringResource(R.string.show_more, list.size - few))
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, Modifier.padding(4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun PlaceRow(icon: Int, name: String, area: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(name, style = MaterialTheme.typography.titleMedium)
            if (area.isNotEmpty()) Text(area, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
