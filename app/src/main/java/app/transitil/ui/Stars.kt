package app.transitil.ui

import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.transitil.R
import app.transitil.data.LineRef
import app.transitil.data.Stop

/** Which stops and lines are favourites, and what a tap on a star does. */
class Stars(val stops: Set<Int>, val lines: Set<String>, val onStop: (Stop) -> Unit, val onLine: (LineRef) -> Unit)

/** Null where stars make no sense, such as when choosing where a route starts. */
val LocalStars = staticCompositionLocalOf<Stars?> { null }

@Composable
fun StopStar(stop: Stop) {
    val stars = LocalStars.current ?: return
    Star((stop.parent ?: stop.id) in stars.stops, stop.name) { stars.onStop(stop) }
}

@Composable
fun LineStar(line: LineRef) {
    val stars = LocalStars.current?.takeIf { line.key.isNotEmpty() } ?: return
    val name = if (line.number.isEmpty()) line.description else stringResource(R.string.line_number, line.number)
    Star(line.key in stars.lines, name) { stars.onLine(line) }
}

@Composable
private fun Star(on: Boolean, name: String, onToggle: () -> Unit) = IconToggleButton(on, { onToggle() }) {
    Icon(
        painterResource(if (on) R.drawable.ic_star_filled else R.drawable.ic_star),
        stringResource(if (on) R.string.star_remove else R.string.star_add, name),
        tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
