package pk.savte.field.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pk.savte.field.domain.logic.Plates
import pk.savte.field.ui.theme.Barlow
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.PlateStyle

private val PlateFace = Color(0xFFF2EEDD)
private val PlateInk = Color(0xFF17191B)
private val PlateWrong = Color(0xFFB3261E)

/** A number plate, drawn as one. With [expected] set, characters that differ are marked in red and underlined. */
@Composable
fun NumberPlate(text: String, modifier: Modifier = Modifier, expected: String? = null, size: TextUnit = 20.sp) {
    if (text.isBlank()) {
        Text(
            "No plate read",
            modifier.border(1.dp, Field.colors.line, RoundedCornerShape(5.dp)).padding(horizontal = 9.dp, vertical = 3.dp),
            style = Field.type.labelMedium, color = Field.colors.muted,
        )
        return
    }
    val wrong = if (expected.isNullOrBlank()) emptySet() else Plates.mismatches(text, expected)
    val shape = RoundedCornerShape(5.dp)
    Row(
        modifier.clip(shape).background(PlateFace).border(1.5.dp, PlateInk, shape).clearAndSetSemantics {
            contentDescription = "Number plate ${text.toList().joinToString(" ")}" + if (wrong.isEmpty()) "" else if (wrong.size == 1) ", one character differs from the target" else ", ${wrong.size} characters differ from the target"
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width((size.value * 0.42f).dp).height((size.value * 1.6f).dp).background(Color(0xFF1F6B4A)))
        Text(
            buildAnnotatedString {
                text.uppercase().forEachIndexed { i, c ->
                    if (i in wrong) withStyle(SpanStyle(color = PlateWrong, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)) { append(c) } else append(c)
                }
            },
            Modifier.padding(horizontal = (size.value * 0.4f).dp),
            style = PlateStyle, fontSize = size, color = PlateInk, maxLines = 1,
        )
    }
}

/** A quiet key and value on one line. */
@Composable
fun Fact(label: String, value: String, modifier: Modifier = Modifier) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = Field.colors.muted)) { append("$label  ") }
            withStyle(SpanStyle(fontFamily = Barlow, fontWeight = FontWeight.SemiBold)) { append(value) }
        },
        modifier, style = Field.type.bodyMedium, color = Field.colors.ink,
    )
}
