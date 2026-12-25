package pk.savte.field.ui.map

import android.graphics.Bitmap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import pk.savte.field.domain.model.BodyType
import pk.savte.field.domain.model.VehicleColor
import pk.savte.field.ui.components.vehicle
import pk.savte.field.ui.theme.FieldColors
import kotlin.math.ceil

/** Draws each picture the map needs once, the first time it is asked for, and hands it to MapLibre. */
class MapPictures(private val density: Density, private val measurer: TextMeasurer, private val label: TextStyle, private val c: FieldColors, private val add: (String, Bitmap) -> Unit) {
    private val made = mutableSetOf<String>()

    private fun picture(name: String, width: Float, height: Float, draw: DrawScope.() -> Unit): String {
        if (made.add(name)) {
            val image = ImageBitmap(ceil(width).toInt().coerceAtLeast(1), ceil(height).toInt().coerceAtLeast(1))
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(width, height), draw)
            // MapLibre reads the size in dp from the bitmap's density.
            add(name, image.asAndroidBitmap().apply { this.density = (this@MapPictures.density.density * 160).toInt() })
        }
        return name
    }

    /** A name with a soft edge in the land's colour, so it stays readable on top of streets. */
    fun label(text: String, strong: Boolean = false): String = with(density) {
        val halo = 3.dp.toPx()
        val style = label.copy(color = if (strong) c.ink else c.muted, shadow = Shadow(c.mapLand, Offset.Zero, 2.5.dp.toPx()))
        val layout = measurer.measure(text, style, maxLines = 1, softWrap = false)
        picture(labelImage(text, strong), layout.size.width + halo * 2, layout.size.height + halo) {
            // One shadow is too faint; three make a clean edge.
            repeat(3) { drawText(layout, topLeft = Offset(halo, halo / 2)) }
        }
    }

    /**
     * A camera. While a car is on its way, a ring fills until it can arrive and then drains while it is due.
     * [ring] is that ring in [STEPS] steps, or null when nothing is expected.
     */
    fun camera(online: Boolean, selected: Boolean, ring: Int?): String = with(density) {
        val size = 44.dp.toPx()
        picture("camera:$online:$selected:$ring", size, size) {
            val r = 17.dp.toPx()
            if (ring != null) {
                drawCircle(c.surface, r)
                drawCircle(c.line, r, style = Stroke(3.dp.toPx()))
                drawArc(c.time, -90f, 360f * ring / STEPS, false, center - Offset(r, r), Size(r * 2, r * 2), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            }
            val dot = if (selected) 9.dp.toPx() else 6.5f.dp.toPx()
            drawCircle(c.surface, dot + 2.dp.toPx())
            drawCircle(if (!online) c.muted else if (ring != null) c.time else c.accent, dot)
            if (selected) drawCircle(c.accent, dot + 5.dp.toPx(), style = Stroke(2.dp.toPx()))
        }
    }

    /** Solid green when the place is confirmed, dashed when it still waits for a decision. [first] adds the stem down to the camera. */
    fun car(body: BodyType, color: VehicleColor, confirmed: Boolean, first: Boolean): String = with(density) {
        val w = 50.dp.toPx()
        val h = 28.dp.toPx()
        val stem = if (first) 9.dp.toPx() else 0f
        picture("car:$body:$color:$confirmed:$first", w, h + stem) {
            val edge = 1.dp.toPx()
            val line = if (confirmed) c.confirm else c.accent
            val box = Size(w - edge * 2, h - edge * 2)
            val corner = CornerRadius(7.dp.toPx())
            if (first) drawLine(line, Offset(w / 2, h - edge), Offset(w / 2, h + stem), 1.6.dp.toPx())
            drawRoundRect(c.surface, Offset(edge, edge), box, corner)
            drawRoundRect(line, Offset(edge, edge), box, corner, style = Stroke(1.6.dp.toPx(), pathEffect = if (confirmed) null else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
            translate(6.dp.toPx(), 5.5.dp.toPx()) { vehicle(body, color, w - 12.dp.toPx(), c.muted) }
        }
    }

    companion object {
        const val STEPS = 24
    }
}
