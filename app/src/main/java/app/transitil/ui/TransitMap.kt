package app.transitil.ui

import android.graphics.Color
import android.opengl.GLES20
import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.transitil.R
import app.transitil.data.GeoPoint
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.not
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

/** Where the camera should go. A new [key] moves it again even to the same place. */
data class CameraTarget(val points: List<GeoPoint>, val zoom: Double, val key: Any)

/** Replaced in tests that cannot run the native map. */
val LocalMapEnabled = staticCompositionLocalOf { true }

private const val PATH = "transit-path"
private const val PATH_STOPS = "transit-path-stops"
private const val PIN = "transit-pin"
private const val ME = "transit-me"
private const val VEHICLES = "transit-vehicles"
private const val STYLE_WAIT_MS = 12_000L
private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

/** Shown when the map cannot be downloaded. Without a background layer the screen would be black. */
private fun blankStyle(color: Int) = """{"version":8,"sources":{},
    "layers":[{"id":"background","type":"background","paint":{"background-color":"#%06x"}}]}""".format(color and 0xFFFFFF)

private fun List<GeoPoint>.asPoints() = joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") {
    """{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[${it.lon},${it.lat}]}}"""
}

private fun List<GeoPoint>.asLine() = if (size < 2) EMPTY else
    joinToString(",", """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""", "]}}") { "[${it.lon},${it.lat}]" }

@Composable
fun TransitMap(
    dark: Boolean,
    label: String,
    camera: CameraTarget?,
    modifier: Modifier = Modifier,
    path: List<GeoPoint> = emptyList(),
    pathStops: List<GeoPoint> = emptyList(),
    pin: GeoPoint? = null,
    me: GeoPoint? = null,
    vehicles: List<GeoPoint> = emptyList(),
) {
    if (!LocalMapEnabled.current) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val colors = MaterialTheme.colorScheme
    val brand = colors.primary.toArgb()
    val onBrand = colors.onPrimary.toArgb()
    val background = colors.background.toArgb()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var saved by rememberSaveable { mutableStateOf<DoubleArray?>(null) }
    var shownKey by rememberSaveable { mutableStateOf<String?>(null) }

    val view = remember {
        MapLibre.getInstance(context)
        MapView(context, MapLibreMapOptions.createFromAttributes(context).foregroundLoadColor(background)).apply {
            onCreate(null)
            clearStaleGraphicsErrors()
        }
    }
    DisposableEffect(lifecycle, view) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { view.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { view.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) view.onPause()
            if (started) view.onStop()
            view.onDestroy()
        }
    }

    AndroidView({ view }, modifier.semantics { contentDescription = label })

    LaunchedEffect(view) {
        view.getMapAsync { m ->
            m.uiSettings.apply {
                isLogoEnabled = false
                // The credit line is always on screen, drawn by the caller.
                isAttributionEnabled = false
                isRotateGesturesEnabled = false
                isTiltGesturesEnabled = false
                compassGravity = Gravity.TOP or Gravity.START
            }
            m.setMinZoomPreference(6.0)
            val at = saved
            m.cameraPosition = if (at != null) CameraPosition.Builder().target(LatLng(at[0], at[1])).zoom(at[2]).build()
            else CameraPosition.Builder().target(LatLng(31.9, 34.95)).zoom(7.5).build()
            m.addOnCameraIdleListener {
                // Without a size yet, or after closing, the position is meaningless and would reopen as a black map.
                if (view.width > 0 && !view.isDestroyed) m.cameraPosition.target?.let { saved = doubleArrayOf(it.latitude, it.longitude, m.cameraPosition.zoom) }
            }
            map = m
        }
    }

    LaunchedEffect(map, dark) {
        val m = map ?: return@LaunchedEffect
        style = null
        fun ready(s: Style) {
            preferHebrew(s)
            // Tall buildings hide the streets and stops behind them.
            s.layers.filterIsInstance<FillExtrusionLayer>().forEach { s.removeLayer(it) }
            addLayers(s, context, brand, onBrand, background)
            style = s
        }
        var failed = false
        fun giveUp() {
            // Without a connection the line is still drawn, on an empty background.
            if (!failed && style == null) {
                failed = true
                m.setStyle(Style.Builder().fromJson(blankStyle(background))) { ready(it) }
            }
        }
        val failure = MapView.OnDidFailLoadingMapListener { giveUp() }
        view.addOnDidFailLoadingMapListener(failure)
        try {
            m.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/${if (dark) "dark" else "liberty"}")) {
                ready(it)
            }
            // A weak connection can hang without ever failing.
            delay(STYLE_WAIT_MS)
            giveUp()
            awaitCancellation()
        } finally {
            view.removeOnDidFailLoadingMapListener(failure)
        }
    }

    fun set(source: String, json: String) { (style?.getSource(source) as? GeoJsonSource)?.setGeoJson(json) }
    LaunchedEffect(style, path) { set(PATH, path.asLine()) }
    LaunchedEffect(style, pathStops) { set(PATH_STOPS, pathStops.asPoints()) }
    LaunchedEffect(style, pin) { set(PIN, listOfNotNull(pin).asPoints()) }
    LaunchedEffect(style, vehicles) { set(VEHICLES, vehicles.asPoints()) }
    LaunchedEffect(style, me) { set(ME, listOfNotNull(me).asPoints()) }
    LaunchedEffect(map, camera) {
        val m = map ?: return@LaunchedEffect
        if (camera == null || camera.points.isEmpty() || shownKey == camera.key.toString()) return@LaunchedEffect
        val spots = camera.points.map { LatLng(it.lat, it.lon) }
        view.awaitSize()
        shownKey = camera.key.toString()
        if (spots.distinct().size == 1) m.animateCamera(CameraUpdateFactory.newLatLngZoom(spots[0], camera.zoom))
        else m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(spots).build(), 90))
    }
}

private suspend fun MapView.awaitSize() {
    while (width == 0 || height == 0) withFrameNanos { }
}

/**
 * MapLibre asks the graphics driver for a value that some devices do not have, and later mistakes the leftover error
 * for a failure to load letters and icons, so none appear (maplibre-native issue 5114). Reading the error clears it.
 */
private fun MapView.clearStaleGraphicsErrors() {
    val clear = Runnable { repeat(8) { if (GLES20.glGetError() == GLES20.GL_NO_ERROR) return@Runnable } }
    var frames = 0
    addOnDidFinishRenderingFrameListener(
        MapView.OnDidFinishRenderingFrameListener { _, _, _ -> if (frames++ < 10) queueEvent(clear) },
    )
    addOnDidFinishLoadingStyleListener { queueEvent(clear) }
}

/** Place names in Hebrew where the map has them, otherwise the local name. Road shields stay as they are. */
private fun preferHebrew(style: Style) {
    style.layers.filterIsInstance<SymbolLayer>().filter { "name" in (it.textField.expression?.toString() ?: "") }
        .forEach { it.setProperties(textField(Expression.coalesce(get("name:he"), get("name")))) }
}

private fun addLayers(style: Style, context: android.content.Context, brand: Int, onBrand: Int, background: Int) {
    val density = context.resources.displayMetrics.density
    fun icon(name: String, drawable: Int, circle: Boolean) {
        val size = ((if (circle) 28 else 36) * density).toInt()
        val bitmap = createBitmap(size, size)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        if (circle) {
            paint.color = background
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
            paint.color = brand
            canvas.drawCircle(size / 2f, size / 2f, size / 2f - 2 * density, paint)
        }
        val inset = if (circle) (6 * density).toInt() else 0
        val d = DrawableCompat.wrap(ContextCompat.getDrawable(context, drawable)!!).mutate()
        DrawableCompat.setTint(d, if (circle) onBrand else 0xFFCC2F2F.toInt())
        d.setBounds(inset, inset, size - inset, size - inset)
        d.draw(canvas)
        style.addImage(name, bitmap)
    }
    icon("bus", R.drawable.ic_bus, true)
    icon("pin", R.drawable.ic_pin, false)

    style.addSource(GeoJsonSource(PATH, EMPTY))
    style.addLayer(LineLayer("path-line", PATH).withProperties(
        lineColor(brand), lineWidth(5f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
    style.addSource(GeoJsonSource(PATH_STOPS, EMPTY))
    style.addLayer(CircleLayer("path-stops", PATH_STOPS).withProperties(
        circleRadius(4.5f), circleColor(background), circleStrokeColor(brand), circleStrokeWidth(2.5f)))

    style.addSource(GeoJsonSource(PIN, EMPTY))
    style.addLayer(SymbolLayer("pin-icon", PIN).withProperties(
        iconImage("pin"), iconAllowOverlap(true), iconAnchor(Property.ICON_ANCHOR_BOTTOM)))
    style.addSource(GeoJsonSource(ME, EMPTY))
    style.addLayer(CircleLayer("me-dot", ME).withProperties(
        circleColor(0xFF2F7DE1.toInt()), circleRadius(7f), circleStrokeColor(Color.WHITE), circleStrokeWidth(3f)))
    style.addSource(GeoJsonSource(VEHICLES, EMPTY))
    style.addLayer(SymbolLayer("vehicle-icon", VEHICLES).withProperties(iconImage("bus"), iconAllowOverlap(true), iconSize(1.35f)))
}

/** The map licences require this credit to stay visible. */
@Composable
fun MapCredit(onClick: () -> Unit, modifier: Modifier = Modifier) = Text(
    "\u2066" + stringResource(R.string.map_credit) + "\u2069",
    modifier.background(MaterialTheme.colorScheme.background.copy(alpha = .8f)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
    // Keeps its size with large text, so that it does not cover the map.
    style = MaterialTheme.typography.labelSmall, fontSize = with(LocalDensity.current) { 12.dp.toSp() },
)
