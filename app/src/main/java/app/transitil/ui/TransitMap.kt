package app.transitil.ui

import android.graphics.Color
import android.graphics.RectF
import android.opengl.GLES20
import android.view.Gravity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.transitil.R
import app.transitil.data.GeoPoint
import app.transitil.data.Mode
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
import org.maplibre.android.style.expressions.Expression.literal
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
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource

/** Where the camera should go. A new [key] moves it again even to the same place. */
data class CameraTarget(val points: List<GeoPoint>, val zoom: Double, val key: Any)

/** Replaced in tests that cannot run the native map. */
val LocalMapEnabled = staticCompositionLocalOf { true }

private const val STOPS = "transit-stops"
private const val PATH = "transit-path"
private const val PATH_STOPS = "transit-path-stops"
private const val PIN = "transit-pin"
private const val ME = "transit-me"
private const val VEHICLES = "transit-vehicles"
private const val STYLE_WAIT_MS = 12_000L
private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

/**
 * Shown when the map cannot be downloaded. Without a background layer the screen would be black. The letters come
 * from the APK, because stops are not drawn at all until the letters of their names have loaded.
 */
private fun blankStyle(color: Int) = """{"version":8,"glyphs":"asset://fonts/{fontstack}/{range}.pbf","sources":{},
    "layers":[{"id":"background","type":"background","paint":{"background-color":"#%06x"}}]}""".format(color and 0xFFFFFF)
private val FONT = arrayOf("Noto Sans Regular")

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
    stopsGeoJson: String? = null,
    path: List<GeoPoint> = emptyList(),
    pathStops: List<GeoPoint> = emptyList(),
    pin: GeoPoint? = null,
    me: GeoPoint? = null,
    vehicles: List<GeoPoint> = emptyList(),
    attempt: Int = 0,
    onStop: (Int) -> Unit = {},
    onLongPress: (GeoPoint) -> Unit = {},
    onLoadFailed: (Boolean) -> Unit = {},
) {
    if (!LocalMapEnabled.current) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val colors = MaterialTheme.colorScheme
    val brand = colors.primary.toArgb()
    val onBrand = colors.onPrimary.toArgb()
    val background = colors.background.toArgb()
    val text = colors.onBackground.toArgb()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val currentOnStop by rememberUpdatedState(onStop)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentOnFailed by rememberUpdatedState(onLoadFailed)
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
            m.addOnMapClickListener { point ->
                val p = m.projection.toScreenLocation(point)
                val r = 24 * context.resources.displayMetrics.density
                val hit = m.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), "stops-icon", "stops-dot", "stops-cluster")
                val stop = hit.filter { it.hasProperty("id") }.minByOrNull {
                    val g = it.geometry() as org.maplibre.geojson.Point
                    val s = m.projection.toScreenLocation(LatLng(g.latitude(), g.longitude()))
                    (s.x - p.x) * (s.x - p.x) + (s.y - p.y) * (s.y - p.y)
                }
                when {
                    stop != null -> currentOnStop(stop.getNumberProperty("id").toInt())
                    hit.isNotEmpty() -> m.animateCamera(CameraUpdateFactory.newLatLngZoom(point, m.cameraPosition.zoom + 2))
                }
                hit.isNotEmpty()
            }
            m.addOnMapLongClickListener { currentOnLongPress(GeoPoint(it.latitude, it.longitude)); true }
            map = m
        }
    }

    LaunchedEffect(map, dark, attempt) {
        val m = map ?: return@LaunchedEffect
        style = null
        fun ready(s: Style) {
            preferHebrew(s)
            // Tall buildings hide the streets and stops behind them.
            s.layers.filterIsInstance<FillExtrusionLayer>().forEach { s.removeLayer(it) }
            addLayers(s, context, brand, onBrand, background, text)
            style = s
        }
        var failed = false
        fun giveUp() {
            // Without a connection the stops are still drawn, on an empty background.
            if (!failed && style == null) {
                failed = true
                currentOnFailed(true)
                m.setStyle(Style.Builder().fromJson(blankStyle(background))) { ready(it) }
            }
        }
        val failure = MapView.OnDidFailLoadingMapListener { giveUp() }
        view.addOnDidFailLoadingMapListener(failure)
        try {
            m.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/${if (dark) "dark" else "liberty"}")) {
                currentOnFailed(false)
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
    LaunchedEffect(style, stopsGeoJson) { set(STOPS, stopsGeoJson ?: EMPTY) }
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

private fun addLayers(style: Style, context: android.content.Context, brand: Int, onBrand: Int, background: Int, text: Int) {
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
    icon("mode-3", Mode.BUS.icon(), true)
    icon("mode-2", Mode.RAIL.icon(), true)
    icon("mode-0", Mode.TRAM.icon(), true)
    icon("mode-5", Mode.CABLE.icon(), true)
    icon("pin", R.drawable.ic_pin, false)

    style.addSource(GeoJsonSource(PATH, EMPTY))
    style.addLayer(LineLayer("path-line", PATH).withProperties(
        lineColor(brand), lineWidth(5f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
    style.addSource(GeoJsonSource(PATH_STOPS, EMPTY))
    style.addLayer(CircleLayer("path-stops", PATH_STOPS).withProperties(
        circleRadius(4.5f), circleColor(background), circleStrokeColor(brand), circleStrokeWidth(2.5f)))

    style.addSource(GeoJsonSource(STOPS, EMPTY,
        GeoJsonOptions().withCluster(true).withClusterMaxZoom(13).withClusterRadius(60)))
    val single = not(has("point_count"))
    style.addLayer(CircleLayer("stops-cluster", STOPS).withFilter(has("point_count")).withProperties(
        circleColor(brand), circleStrokeColor(background), circleStrokeWidth(2f),
        circleRadius(Expression.step(get("point_count"), literal(14f), Expression.stop(20, 18f), Expression.stop(200, 23f), Expression.stop(2000, 28f)))))
    style.addLayer(SymbolLayer("stops-count", STOPS).withFilter(has("point_count")).withProperties(
        textField(get("point_count_abbreviated")), textFont(FONT), textSize(13f), textColor(onBrand), textAllowOverlap(true)))
    style.addLayer(CircleLayer("stops-dot", STOPS).withFilter(single).withProperties(
        circleColor(brand), circleRadius(5f), circleStrokeColor(background), circleStrokeWidth(1.5f)).apply { maxZoom = 14.5f })
    style.addLayer(SymbolLayer("stops-icon", STOPS).withFilter(single).withProperties(
        iconImage(Expression.concat(literal("mode-"), Expression.toString(get("kind")))), iconAllowOverlap(true)).apply { minZoom = 14.5f })
    style.addLayer(SymbolLayer("stops-name", STOPS).withFilter(single).withProperties(
        textField(get("name")), textFont(FONT), textSize(12f), textColor(text), textHaloColor(background), textHaloWidth(1.5f),
        textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(arrayOf(0f, 1.3f)), textOptional(true)).apply { minZoom = 15.5f })

    style.addSource(GeoJsonSource(PIN, EMPTY))
    style.addLayer(SymbolLayer("pin-icon", PIN).withProperties(
        iconImage("pin"), iconAllowOverlap(true), iconAnchor(Property.ICON_ANCHOR_BOTTOM)))
    style.addSource(GeoJsonSource(ME, EMPTY))
    style.addLayer(CircleLayer("me-dot", ME).withProperties(
        circleColor(0xFF2F7DE1.toInt()), circleRadius(7f), circleStrokeColor(Color.WHITE), circleStrokeWidth(3f)))
    style.addSource(GeoJsonSource(VEHICLES, EMPTY))
    style.addLayer(SymbolLayer("vehicle-icon", VEHICLES).withProperties(iconImage("mode-3"), iconAllowOverlap(true), iconSize(1.35f)))
}
