package pk.savte.field.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import pk.savte.field.domain.model.BodyType
import pk.savte.field.domain.model.VehicleColor
import pk.savte.field.ui.theme.Field

/** Outlines on a 200 by 90 grid, shared with the gateway's image generator. */
private class Shape(val body: List<Float>, val front: List<Float>, val rear: List<Float>, val wheels: Pair<Float, Float>)

private fun pts(vararg v: Int) = v.map { it.toFloat() }
private val Shapes = mapOf(
    BodyType.SEDAN to Shape(pts(8, 52, 40, 46, 66, 22, 126, 20, 156, 44, 190, 50, 193, 74, 8, 74), pts(58, 44, 72, 27, 94, 26, 94, 44), pts(100, 44, 100, 26, 123, 26, 143, 44), 46f to 154f),
    BodyType.HATCHBACK to Shape(pts(16, 52, 46, 46, 72, 20, 150, 18, 172, 44, 180, 52, 180, 74, 16, 74), pts(62, 44, 78, 26, 104, 25, 104, 44), pts(110, 44, 110, 25, 145, 25, 158, 44), 50f to 148f),
    BodyType.SUV to Shape(pts(10, 48, 44, 42, 64, 12, 168, 10, 184, 42, 190, 50, 190, 74, 10, 74), pts(58, 40, 72, 18, 104, 17, 104, 40), pts(110, 40, 110, 17, 160, 17, 172, 40), 46f to 154f),
    BodyType.PICKUP to Shape(pts(8, 48, 42, 42, 62, 14, 108, 13, 116, 40, 192, 40, 192, 72, 8, 72), pts(56, 40, 70, 20, 82, 20, 82, 40), pts(88, 40, 88, 20, 103, 20, 109, 40), 44f to 158f),
    BodyType.VAN to Shape(pts(10, 46, 34, 14, 184, 10, 190, 20, 190, 74, 10, 74), pts(26, 40, 42, 20, 72, 19, 72, 40), pts(80, 40, 80, 19, 176, 17, 176, 40), 42f to 156f),
)

private fun List<Float>.path(s: Float) = Path().also { p ->
    chunked(2).forEachIndexed { i, (x, y) -> if (i == 0) p.moveTo(x * s, y * s) else p.lineTo(x * s, y * s) }
    p.close()
}

fun DrawScope.vehicle(body: BodyType, color: VehicleColor, width: Float, outline: Color) {
    val shape = Shapes[body] ?: Shapes.getValue(BodyType.SEDAN)
    val s = width / 200f
    val paint = Color(color.argb)
    val hull = shape.body.path(s)
    drawPath(hull, paint)
    drawRect(Color.Black.copy(alpha = 0.22f), Offset(10 * s, 62 * s), Size(180 * s, 11 * s))
    drawPath(hull, outline, style = Stroke(1.6f * s))
    drawPath(shape.front.path(s), Color(0xFF1E2C36))
    drawPath(shape.rear.path(s), Color(0xFF1E2C36))
    for (x in listOf(shape.wheels.first, shape.wheels.second)) {
        drawCircle(Color(0xFF141618), 13.5f * s, Offset(x * s, 75 * s))
        drawCircle(Color(0xFF8E9498), 7.5f * s, Offset(x * s, 75 * s))
    }
    drawOval(Color(0xFFFAE2A0), Offset(12 * s, 52 * s), Size(10 * s, 6 * s))
    drawRect(Color(0xFFC43428), Offset(183 * s, 52 * s), Size(6 * s, 6 * s))
}

/** The vehicle alone, for lists and forms. */
@Composable
fun VehicleArt(body: BodyType, color: VehicleColor, modifier: Modifier = Modifier) {
    val outline = Field.colors.muted.copy(alpha = 0.55f)
    val label = "${color.label} ${body.label}"
    Canvas(modifier.semantics { contentDescription = label }) {
        val w = minOf(size.width, size.height * 200f / 90f)
        translate((size.width - w) / 2, (size.height - w * 90f / 200f) / 2) { vehicle(body, color, w, outline) }
    }
}

/** A drawn camera frame, used in the demo and whenever the real image cannot be loaded. */
@Composable
private fun DrawnFrame(body: BodyType, color: VehicleColor, plate: String, tight: Boolean) {
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val horizon = size.height * 0.56f
            drawRect(Brush.verticalGradient(listOf(Color(0xFF182530), Color(0xFF324552)), endY = horizon))
            var x = 0f
            var i = 0
            while (x < size.width) {
                val h = size.height * (0.12f + 0.22f * ((i * 37 % 10) / 10f))
                val w = size.width * 0.13f
                drawRect(Color(0xFF1C242B), Offset(x, horizon - h), Size(w * 0.86f, h))
                repeat(3) { k -> drawRect(Color(0xFFA88E58), Offset(x + w * (0.15f + 0.22f * k), horizon - h * (0.35f + 0.18f * k)), Size(w * 0.07f, w * 0.1f)) }
                x += w
                i++
            }
            drawRect(Color(0xFF343A3E), Offset(0f, horizon), Size(size.width, size.height - horizon))
            repeat(6) { k -> drawRect(Color(0xFFBABAAE), Offset(size.width * (0.02f + k * 0.18f), size.height * 0.92f), Size(size.width * 0.1f, size.height * 0.018f)) }
            val w = size.width * if (tight) 0.94f else 0.68f
            val y0 = size.height * 0.9f - w * 0.44f
            translate((size.width - w) / 2, y0) {
                drawOval(Color.Black.copy(alpha = 0.35f), Offset(0f, w * 0.38f), Size(w, w * 0.09f))
                vehicle(body, color, w, Color.Black.copy(alpha = 0.25f))
                if (!tight) drawRect(Color(0xFFFFB238), Offset(-w * 0.02f, w * 0.02f), Size(w * 1.04f, w * 0.44f), style = Stroke(2.dp.toPx()))
            }
        }
        if (plate.isNotBlank()) NumberPlate(plate, Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp))
        Text(
            "Drawn from the report", Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color(0xB30C1013), RoundedCornerShape(4.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            style = Field.type.labelSmall, color = Color(0xFFEAF1F0),
        )
    }
}

/** Turns the gateway's relative image paths into full addresses. Photos still on this phone pass through. */
val LocalImageAddress = staticCompositionLocalOf<(String) -> Any> { { it } }

/** Evidence from the gateway, or a drawing of the same facts when there is no image. */
@Composable
fun EvidenceImage(url: String?, body: BodyType, color: VehicleColor, plate: String, tight: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.background(Color(0xFF182530)).semantics { contentDescription = "Camera image, ${color.label} ${body.label}" }) {
        if (url == null) {
            DrawnFrame(body, color, plate, tight)
        } else {
            SubcomposeAsyncImage(
                model = LocalImageAddress.current(url), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                loading = { Shimmer(Modifier.fillMaxSize()) }, error = { DrawnFrame(body, color, plate, tight) },
            )
        }
    }
}
