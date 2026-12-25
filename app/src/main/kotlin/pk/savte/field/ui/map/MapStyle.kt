package pk.savte.field.ui.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import pk.savte.field.domain.model.GeoPoint
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.StreetKind
import pk.savte.field.ui.theme.FieldColors

/** Names of the sources that change while the map is open. */
object MapSource {
    const val WINDOWS = "windows"
    const val CAMERAS = "cameras"
    const val CARS = "cars"
    const val HERE = "here"
}

/** MapLibre writes text only with downloaded fonts, so every label is a small picture made by the app. */
fun labelImage(text: String, strong: Boolean = false) = (if (strong) "camera-name:" else "name:") + text

/**
 * The whole map as one MapLibre style. All its data is inside it: no tiles, no fonts and no icons are fetched,
 * so it draws the same with no network at all.
 */
object MapStyle {
    /** The ring that spreads from a camera while a car is due there. */
    const val PULSE = "camera-pulse"

    fun json(map: MapPack, c: FieldColors): String = buildJsonObject {
        put("version", 8)
        put("name", map.name)
        putJsonObject("sources") {
            val (lakes, streams) = map.water.partition { it.size > 3 && it.first() == it.last() }
            source("parks", polygons(map.parks))
            source("lakes", polygons(lakes))
            source("streams", lines(streams.map { it to null }))
            source("streets", features(map.streets.map { s -> feature(line(s.path)) { put("kind", s.kind.name); if (s.name.isNotEmpty()) put("label", labelImage(s.name)) } } +
                map.minorRoads.map { feature(line(it)) { put("kind", StreetKind.LOCAL.name) } }))
            source("network", lines(map.roads.map { it.path to null }))
            source("places", features(map.places.map { feature(point(it.position)) { put("label", labelImage(it.name)) } }))
            listOf(MapSource.WINDOWS, MapSource.CAMERAS, MapSource.CARS, MapSource.HERE).forEach { source(it, features(emptyList())) }
        }
        putJsonArray("layers") {
            val real = map.streets.isNotEmpty()
            addJsonObject {
                put("id", "land")
                put("type", "background")
                putJsonObject("paint") { put("background-color", c.mapLand.css()) }
            }
            layer("parks", "fill", "parks") { put("fill-color", c.mapPark.css()) }
            layer("lakes", "fill", "lakes") { put("fill-color", c.mapWater.css()) }
            stroke("streams", "streams", c.mapWater, if (real) width(1.5, 5.0) else width(12.0, 60.0))
            val kinds = listOf(Triple(StreetKind.LOCAL, width(0.8, 9.0), c.mapMinor), Triple(StreetKind.SECOND, width(1.8, 13.0), c.mapMinor), Triple(StreetKind.MAIN, width(2.6, 17.0), c.mapRoad))
            // Light streets on light land need an edge to be seen; on a dark map the fill is enough.
            if (!c.dark) kinds.forEach { (kind, w, _) -> stroke("${kind.name}-edge", "streets", c.line, w, only = kind, wider = 1.4) }
            kinds.forEach { (kind, w, color) -> stroke(kind.name, "streets", color, w, only = kind) }
            // The roads between cameras stand out from the rest, because these are the ones being watched.
            if (!c.dark) stroke("network-edge", "network", c.line, width(4.0, 20.0))
            stroke("network", "network", c.mapRoad, width(3.0, 18.0))
            stroke("network-watch", "network", c.accent.copy(alpha = 0.32f), width(1.0, 3.0))
            stroke("window-road", MapSource.WINDOWS, c.time, width(1.4, 3.0), part = "road", dash = true, opacity = 0.4)
            stroke("window-glow", MapSource.WINDOWS, c.time, width(12.0, 30.0), part = "now", opacity = 0.22)
            stroke("window-now", MapSource.WINDOWS, c.time, width(4.0, 12.0), part = "now", opacity = 1.0)
            symbols("street-names", "streets", minZoom = 13.6) {
                put("symbol-placement", "line")
                put("symbol-spacing", 320)
                put("icon-rotation-alignment", "map")
                put("icon-keep-upright", true)
                put("icon-padding", 6)
            }
            symbols("place-names", "places", minZoom = 0.0) {}
            addJsonObject {
                put("id", "here")
                put("type", "circle")
                put("source", MapSource.HERE)
                putJsonObject("paint") {
                    put("circle-radius", 6.5)
                    put("circle-color", "#2F7CF6")
                    put("circle-stroke-width", 2.5)
                    put("circle-stroke-color", "#FFFFFF")
                }
            }
            addJsonObject {
                put("id", PULSE)
                put("type", "circle")
                put("source", MapSource.CAMERAS)
                putJsonArray("filter") { add("=="); addJsonArray { add("get"); add("due") }; add(true) }
                putJsonObject("paint") {
                    put("circle-radius", 0)
                    put("circle-color", c.time.css())
                }
            }
            symbols("cameras", MapSource.CAMERAS, minZoom = 0.0, image = "icon") {
                put("icon-allow-overlap", true)
                put("icon-ignore-placement", true)
            }
            symbols("camera-names", MapSource.CAMERAS, minZoom = 0.0) {
                put("icon-anchor", "top")
                putJsonArray("icon-offset") { add(0); add(15) }
            }
            symbols("cars", MapSource.CARS, minZoom = 0.0, image = "icon") {
                put("icon-allow-overlap", true)
                put("icon-ignore-placement", true)
                put("icon-anchor", "bottom")
                putJsonArray("icon-offset") { add("get"); add("offset") }
            }
        }
    }.toString()

    // ---- GeoJSON

    fun point(p: GeoPoint) = geometry("Point", p.json())
    fun line(points: List<GeoPoint>) = geometry("LineString", JsonArray(points.map { it.json() }))

    fun feature(geometry: JsonObject, properties: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("type", "Feature")
        putJsonObject("properties", properties)
        put("geometry", geometry)
    }

    fun features(all: List<JsonObject>) = buildJsonObject {
        put("type", "FeatureCollection")
        put("features", JsonArray(all))
    }

    private fun geometry(type: String, coordinates: JsonElement) = buildJsonObject {
        put("type", type)
        put("coordinates", coordinates)
    }

    private fun GeoPoint.json() = JsonArray(listOf(JsonPrimitive(lon), JsonPrimitive(lat)))
    private fun lines(all: List<Pair<List<GeoPoint>, Nothing?>>) = features(all.map { feature(line(it.first)) })
    private fun polygons(all: List<List<GeoPoint>>) = features(
        all.filter { it.size > 2 }.map { ring -> feature(geometry("Polygon", JsonArray(listOf(JsonArray((if (ring.first() == ring.last()) ring else ring + ring.first()).map { it.json() }))))) },
    )

    // ---- style pieces

    private fun JsonObjectBuilder.source(id: String, data: JsonObject) = putJsonObject(id) {
        put("type", "geojson")
        put("data", data)
    }

    /** Line width in dp, growing with the zoom like the road itself does. */
    private fun width(far: Double, near: Double) = far to near

    private fun JsonArrayBuilder.stroke(
        id: String, source: String, color: Color, width: Pair<Double, Double>, only: StreetKind? = null, part: String? = null, dash: Boolean = false, opacity: Double? = null, wider: Double = 0.0,
    ) = addJsonObject {
        put("id", id)
        put("type", "line")
        put("source", source)
        val (key, value) = if (only != null) "kind" to only.name else "part" to part
        if (value != null) putJsonArray("filter") {
            add("==")
            addJsonArray { add("get"); add(key) }
            add(value)
        }
        putJsonObject("layout") {
            put("line-cap", if (dash) "butt" else "round")
            put("line-join", "round")
        }
        putJsonObject("paint") {
            put("line-color", color.css())
            putJsonArray("line-width") {
                add("interpolate")
                addJsonArray { add("exponential"); add(1.5) }
                addJsonArray { add("zoom") }
                add(12); add(width.first + wider)
                add(17); add(width.second + wider)
            }
            if (dash) putJsonArray("line-dasharray") { add(3); add(3) }
            // Less likely roads are fainter.
            if (opacity != null) putJsonArray("line-opacity") { add("*"); add(opacity); addJsonArray { add("get"); add("strength") } }
        }
    }

    private fun JsonArrayBuilder.layer(id: String, type: String, source: String, paint: JsonObjectBuilder.() -> Unit) = addJsonObject {
        put("id", id)
        put("type", type)
        put("source", source)
        putJsonObject("paint", paint)
    }

    private fun JsonArrayBuilder.symbols(id: String, source: String, minZoom: Double, image: String = "label", layout: JsonObjectBuilder.() -> Unit) = addJsonObject {
        put("id", id)
        put("type", "symbol")
        put("source", source)
        if (minZoom > 0) put("minzoom", minZoom)
        putJsonArray("filter") { add("has"); add(image) }
        putJsonObject("layout") {
            putJsonArray("icon-image") { add("get"); add(image) }
            layout()
        }
    }

    private fun Color.css(): String = toArgb().let { "rgba(${it shr 16 and 255},${it shr 8 and 255},${it and 255},${"%.3f".format(java.util.Locale.ROOT, alpha)})" }
}
