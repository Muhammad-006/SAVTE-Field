package pk.savte.field.domain.logic

import pk.savte.field.domain.model.Bounds
import pk.savte.field.domain.model.GeoPoint
import kotlin.math.cos
import kotlin.math.hypot

/** Flat metres around a map's south-west corner. Accurate to centimetres at district size. */
class Projection(private val bounds: Bounds) {
    private val mPerLat = 111_320.0
    private val mPerLon = mPerLat * cos(Math.toRadians((bounds.south + bounds.north) / 2))
    val widthM = ((bounds.east - bounds.west) * mPerLon).toFloat()
    val heightM = ((bounds.north - bounds.south) * mPerLat).toFloat()
    fun x(p: GeoPoint) = ((p.lon - bounds.west) * mPerLon).toFloat()

    /** Grows downwards, like a screen. */
    fun y(p: GeoPoint) = ((bounds.north - p.lat) * mPerLat).toFloat()

    fun point(x: Float, y: Float) = GeoPoint(bounds.north - y / mPerLat, bounds.west + x / mPerLon)
}

/** A polyline that can be cut by distance, used to light up the part of a road a car can be on. */
class Polyline(private val xs: FloatArray, private val ys: FloatArray) {
    init {
        require(xs.size == ys.size && xs.size >= 2)
    }

    private val along = FloatArray(xs.size).also {
        for (i in 1 until xs.size) it[i] = it[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
    }
    val length get() = along.last()

    /** Point at [fraction] of the length, as x to y. */
    fun point(fraction: Float): Pair<Float, Float> {
        val d = fraction.coerceIn(0f, 1f) * length
        var i = 1
        while (i < xs.size - 1 && along[i] < d) i++
        val span = along[i] - along[i - 1]
        val t = if (span == 0f) 0f else (d - along[i - 1]) / span
        return xs[i - 1] + (xs[i] - xs[i - 1]) * t to ys[i - 1] + (ys[i] - ys[i - 1]) * t
    }

    /** The points between two fractions, ends included. */
    fun slice(from: Float, to: Float): List<Pair<Float, Float>> {
        val a = from.coerceIn(0f, 1f)
        val b = to.coerceIn(a, 1f)
        val inside = xs.indices.filter { along[it] > a * length && along[it] < b * length }.map { xs[it] to ys[it] }
        return listOf(point(a)) + inside + point(b)
    }
}
