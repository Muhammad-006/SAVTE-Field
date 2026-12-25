package pk.savte.field.ui.map

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import pk.savte.field.domain.logic.Polyline
import pk.savte.field.domain.logic.Projection
import pk.savte.field.domain.logic.TargetMarker
import pk.savte.field.domain.logic.WindowPhase
import pk.savte.field.domain.logic.at
import pk.savte.field.domain.model.ArrivalWindow
import pk.savte.field.domain.model.GeoPoint
import pk.savte.field.domain.model.MapPack
import pk.savte.field.ui.components.LocalClock
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.Motion
import pk.savte.field.ui.theme.rememberReducedMotion
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt

/** Moves the map. The screen asks for places; this turns them into camera positions clear of the chips above and the cards below. */
@Stable
class MapViewport {
    internal var map by mutableStateOf<MapLibreMap?>(null)
    internal var size by mutableStateOf(IntSize.Zero)
    internal var density = Density(1f)
    internal var all: List<GeoPoint> = emptyList()
    val ready get() = map != null && size.height > 0

    fun fit(animate: Boolean = true) = showAll(all, animate)

    fun zoomBy(factor: Float) {
        map?.animateCamera(CameraUpdateFactory.zoomBy(ln(factor.toDouble()) / ln(2.0)), Motion.NORMAL)
    }

    fun showAll(points: List<GeoPoint>, animate: Boolean = true) {
        val m = map ?: return
        if (points.isEmpty() || size.height == 0) return
        val update = if (points.distinct().size == 1) {
            CameraUpdateFactory.newLatLngZoom(LatLng(points[0].lat, points[0].lon), CLOSE)
        } else {
            val bounds = LatLngBounds.fromLatLngs(points.map { LatLng(it.lat, it.lon) })
            with(density) {
                // On a short screen the usual margins would leave no room for the map itself.
                val scale = (size.height / 640.dp.toPx()).coerceAtMost(1f)
                CameraUpdateFactory.newLatLngBounds(bounds, 72.dp.roundToPx(), (120.dp.toPx() * scale).roundToInt(), 76.dp.roundToPx(), (170.dp.toPx() * scale).roundToInt())
            }
        }
        if (animate) m.animateCamera(update, Motion.SLOW) else m.moveCamera(update)
    }

    private companion object {
        const val CLOSE = 15.0
    }
}

/**
 * The street map, drawn by MapLibre from data that is already on the phone. The amber stretch of road is where a
 * vehicle can be right now: between the slowest and the fastest it could have driven.
 */
@Composable
fun DistrictMap(
    map: MapPack, windows: List<ArrivalWindow>, markers: List<TargetMarker>, here: GeoPoint?, view: MapViewport, selected: String?, onSelect: (String?) -> Unit, modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val colors = Field.colors
    val clock = LocalClock.current
    val still = rememberReducedMotion()
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val labelStyle = Field.type.labelSmall
    val select by rememberUpdatedState(onSelect)
    val mapView = rememberMapView(context, colors.mapLand.toArgb())
    var style by remember { mutableStateOf<Style?>(null) }
    val roads = remember(map) { Roads(map) }
    val pictures = remember(style) { style?.let { s -> MapPictures(density, measurer, labelStyle, colors) { name, image -> if (s.isFullyLoaded) s.addImage(name, image) } } }

    DisposableEffect(mapView) {
        var gone = false
        mapView.getMapAsync { m ->
            if (gone) return@getMapAsync
            m.uiSettings.run {
                // North stays up, and the credit is written by the screen itself.
                setRotateGesturesEnabled(false)
                setTiltGesturesEnabled(false)
                setCompassEnabled(false)
                setLogoEnabled(false)
                setAttributionEnabled(false)
            }
            m.setMinZoomPreference(11.0)
            m.setMaxZoomPreference(18.0)
            view.map = m
        }
        onDispose {
            gone = true
            view.map = null
        }
    }
    val m = view.map
    LaunchedEffect(m, map, colors) {
        if (m == null) return@LaunchedEffect
        style = null
        val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { MapStyle.json(map, colors) }
        m.setLatLngBoundsForCameraTarget(LatLngBounds.from(map.bounds.north, map.bounds.east, map.bounds.south, map.bounds.west))
        m.setStyle(Style.Builder().fromJson(json)) { style = it }
    }
    LaunchedEffect(view.ready, map) {
        view.all = map.cameras.map { it.position }
        if (view.ready) view.fit(animate = false)
    }
    DisposableEffect(m, map) {
        val reach = with(density) { 36.dp.toPx() }
        val onTap = MapLibreMap.OnMapClickListener { tap ->
            val at = m?.projection?.toScreenLocation(tap)
            val near = map.cameras.map { camera ->
                val p = m?.projection?.toScreenLocation(LatLng(camera.position.lat, camera.position.lon))
                camera to if (at == null || p == null) Float.MAX_VALUE else hypot(p.x - at.x, p.y - at.y)
            }.minByOrNull { it.second }
            select(near?.takeIf { it.second < reach }?.first?.id)
            true
        }
        m?.addOnMapClickListener(onTap)
        onDispose { m?.removeOnMapClickListener(onTap) }
    }

    // Names are drawn once per style: streets and places quietly, cameras strongly.
    LaunchedEffect(pictures, map) {
        val p = pictures ?: return@LaunchedEffect
        map.cameras.forEach { p.label(it.name, strong = true) }
        (map.places.map { it.name } + map.streets.map { it.name }).filter { it.isNotEmpty() }.distinct().chunked(12).forEach { some ->
            some.forEach { p.label(it) }
            withFrameMillis { } // A few per frame, so opening the map never stutters.
        }
    }
    LaunchedEffect(pictures, markers) {
        val p = pictures ?: return@LaunchedEffect
        style?.put(MapSource.CARS, cars(map, markers, p))
    }
    LaunchedEffect(style, here) {
        style?.put(MapSource.HERE, listOfNotNull(here?.let { MapStyle.feature(MapStyle.point(it)) }))
    }
    LaunchedEffect(pictures, map, windows, selected) {
        val p = pictures ?: return@LaunchedEffect
        while (true) {
            val now = clock.now()
            style?.put(MapSource.WINDOWS, windows.flatMap { roads.window(it, now) })
            style?.put(MapSource.CAMERAS, cameras(map, windows, selected, now, p))
            if (windows.isEmpty()) break
            delay(if (still) 1_000 else 160)
        }
    }
    LaunchedEffect(style, still) {
        val ring = style?.getLayer(MapStyle.PULSE) ?: return@LaunchedEffect
        if (still) return@LaunchedEffect
        while (true) {
            val t = withFrameMillis { (it % PULSE_MS) / PULSE_MS.toFloat() }
            ring.setProperties(PropertyFactory.circleRadius(17 * (1 + 1.1f * t)), PropertyFactory.circleOpacity(0.4f * (1 - t)))
            delay(32)
        }
    }

    val summary = "Map of ${map.name} with ${map.cameras.size} cameras. " +
        markers.take(6).joinToString("") { "${it.target.label} was last ${if (it.confirmed) "confirmed" else "reported"} at ${map.cameraName(it.cameraId)}. " } +
        windows.take(4).joinToString(". ") { "Watch ${map.cameraName(it.toCameraId)}" }
    AndroidView(
        { mapView },
        modifier.fillMaxSize().semantics { contentDescription = summary }.onSizeChanged {
            view.density = density
            view.size = it
        },
    )
}

private const val PULSE_MS = 1_900L

private fun Style.put(source: String, all: List<JsonObject>) {
    // The style can be replaced, by a change of theme for example, while an update is on its way.
    if (isFullyLoaded) getSourceAs<GeoJsonSource>(source)?.setGeoJson(MapStyle.features(all).toString())
}

/** A MapView that follows the screen's lifecycle. */
@Composable
private fun rememberMapView(context: Context, land: Int): MapView {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember {
        MapLibre.getInstance(context)
        // A texture fades and slides with the rest of the screen; the default surface would punch a hole in it.
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true).foregroundLoadColor(land)).apply { onCreate(null) }
    }
    DisposableEffect(lifecycle, view) {
        var started = false
        var resumed = false
        fun step(event: Lifecycle.Event) {
            when (event) {
                Lifecycle.Event.ON_START -> if (!started) { view.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> if (!resumed) { view.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> if (resumed) { view.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> if (started) { view.onStop(); started = false }
                else -> Unit
            }
        }
        val observer = LifecycleEventObserver { _, event -> step(event) }
        lifecycle.addObserver(observer) // Replays the events up to now.
        onDispose {
            lifecycle.removeObserver(observer)
            step(Lifecycle.Event.ON_PAUSE)
            step(Lifecycle.Event.ON_STOP)
            view.onDestroy()
        }
    }
    return view
}

/** The camera roads in metres, so a stretch of one can be cut out by time. */
private class Roads(map: MapPack) {
    private val projection = Projection(map.bounds)
    private val lines = map.roads.flatMap { r ->
        listOf(r.from, r.to).map { end ->
            val points = r.pathFrom(end)
            (r.id to end) to Polyline(FloatArray(points.size) { projection.x(points[it]) }, FloatArray(points.size) { projection.y(points[it]) })
        }
    }.toMap()

    fun window(w: ArrivalWindow, now: Long): List<JsonObject> {
        val line = lines[w.roadId to w.fromCameraId] ?: return emptyList()
        val v = w.at(now)
        if (v.phase == WindowPhase.CLOSED) return emptyList()
        fun part(name: String, from: Float, to: Float) = MapStyle.feature(MapStyle.line(line.slice(from, to).map { (x, y) -> projection.point(x, y) })) {
            put("part", name)
            put("strength", (0.45 + 0.55 * w.probability).coerceIn(0.0, 1.0))
        }
        return listOf(part("road", 0f, 1f), part("now", v.roadFrom, v.roadTo))
    }
}

private fun cameras(map: MapPack, windows: List<ArrivalWindow>, selected: String?, now: Long, p: MapPictures): List<JsonObject> {
    val expected = windows.filter { it.endAt > now }.groupBy { it.toCameraId }
    return map.cameras.map { camera ->
        val w = expected[camera.id]?.minByOrNull { it.endAt }
        val v = w?.at(now)
        val due = v?.phase == WindowPhase.OPEN
        val ring = if (w == null || v == null) null else {
            val part = if (due) v.remainingMs.toFloat() / (w.endAt - w.startAt) else 1 - v.remainingMs.toFloat() / (w.startAt - w.departedAt).coerceAtLeast(1)
            (part.coerceIn(0f, 1f) * MapPictures.STEPS).roundToInt()
        }
        MapStyle.feature(MapStyle.point(camera.position)) {
            put("icon", p.camera(camera.online, camera.id == selected, ring))
            put("label", labelImage(camera.name, strong = true))
            put("due", due)
        }
    }
}

/** Cars at the same camera are stacked, so none of them hides another. */
private fun cars(map: MapPack, markers: List<TargetMarker>, p: MapPictures): List<JsonObject> = markers.groupBy { it.cameraId }.flatMap { (cameraId, group) ->
    val at = map.camera(cameraId)?.position ?: return@flatMap emptyList()
    group.mapIndexed { i, marker ->
        MapStyle.feature(MapStyle.point(at)) {
            put("icon", p.car(marker.target.body, marker.target.color, marker.confirmed, first = i == 0))
            putJsonArray("offset") {
                add(0)
                add(-(10 + if (i == 0) 0 else 9 + i * 31))
            }
        }
    }
}
