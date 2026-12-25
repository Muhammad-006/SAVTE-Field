package pk.savte.field.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import pk.savte.field.domain.logic.WindowPhase
import pk.savte.field.domain.logic.at
import pk.savte.field.domain.logic.countdown
import pk.savte.field.domain.logic.percent
import pk.savte.field.domain.model.ArrivalWindow
import pk.savte.field.domain.model.Connection
import pk.savte.field.domain.model.DataSource
import pk.savte.field.domain.model.Sighting
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.repo.Clock
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.Motion
import pk.savte.field.ui.theme.rememberReducedMotion
import pk.savte.field.ui.theme.steady

val LocalClock = staticCompositionLocalOf<Clock> { error("No clock provided") }

/** Gateway time, updated every [periodMs]. Zero means every frame; read it only while drawing. */
@Composable
fun rememberNow(periodMs: Long = 1_000): State<Long> {
    val clock = LocalClock.current
    return produceState(clock.now(), clock, periodMs) {
        while (true) {
            if (periodMs <= 0) withFrameMillis { } else delay(periodMs - clock.now() % periodMs)
            value = clock.now()
        }
    }
}

// ---------------------------------------------------------------- buttons

@Composable
fun FieldButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    fill: Color = Field.colors.accent,
    ink: Color = Field.colors.onAccent,
    quiet: Boolean = false,
    enabled: Boolean = true,
    busy: Boolean = false,
    height: Dp = 52.dp,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, Motion.settle(), label = "press")
    val content = if (quiet) Field.colors.ink else ink
    Surface(
        onClick = onClick, modifier = modifier.graphicsLayer { scaleX = scale; scaleY = scale }.defaultMinSize(minHeight = height), enabled = enabled && !busy,
        shape = RoundedCornerShape(12.dp), color = (if (quiet) Color.Transparent else fill).let { if (enabled) it else it.copy(alpha = it.alpha * 0.4f) },
        contentColor = if (enabled) content else content.copy(alpha = 0.55f), border = if (quiet) BorderStroke(1.dp, Field.colors.line) else null, interactionSource = source,
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), Arrangement.Center, Alignment.CenterVertically) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
            } else if (icon != null) {
                Icon(icon, null, Modifier.size(20.dp))
                Spacer(Modifier.width(9.dp))
            }
            Text(text, style = Field.type.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun GlyphButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = Field.colors.ink, fill: Color = Color.Transparent, enabled: Boolean = true) {
    Box(
        modifier.size(48.dp).clip(CircleShape).background(fill).clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = if (enabled) tint else tint.copy(alpha = 0.4f)) }
}

@Composable
fun Choice(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null) {
    val fill by animateColorAsState(if (selected) Field.colors.accent.copy(alpha = 0.18f) else Color.Transparent, label = "choice")
    val edge by animateColorAsState(if (selected) Field.colors.accent else Field.colors.line, label = "edge")
    Row(
        modifier.clip(RoundedCornerShape(10.dp)).background(fill).border(1.dp, edge, RoundedCornerShape(10.dp))
            .clickable(role = Role.RadioButton, onClick = onClick).semantics { this.selected = selected }.defaultMinSize(minHeight = 44.dp).padding(horizontal = 14.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Field.type.labelMedium, color = if (selected) Field.colors.ink else Field.colors.muted, maxLines = 1)
    }
}

// ---------------------------------------------------------------- text and surfaces

@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val base = modifier.clip(shape).background(Field.colors.surface).border(1.dp, Field.colors.line.copy(alpha = 0.7f), shape)
    Box(if (onClick != null) base.clickable(onClick = onClick) else base) {
        CompositionLocalProvider(LocalContentColor provides Field.colors.ink, content = content)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Row(modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
        Text(text, Modifier.semantics { heading() }, style = Field.type.titleMedium, color = Field.colors.ink)
        if (trailing != null) Text(trailing, style = Field.type.labelMedium.steady(), color = Field.colors.muted)
    }
}

@Composable
fun StatusTag(sighting: Sighting, modifier: Modifier = Modifier) {
    val status = sighting.status
    val c = Field.colors.of(status)
    val icon = when (status) {
        SightingStatus.PENDING -> Glyphs.Radio
        SightingStatus.CONFIRMED -> Glyphs.Check
        SightingStatus.REJECTED -> Glyphs.Close
        SightingStatus.FLAGGED -> Glyphs.Flag
    }
    Tag(sighting.statusLabel, c, modifier, icon)
}

@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(13.dp), tint = color)
            Spacer(Modifier.width(5.dp))
        }
        Text(text, style = Field.type.labelSmall, color = color, maxLines = 1)
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(Field.colors.raised), Alignment.Center) { Icon(icon, null, Modifier.size(28.dp), tint = Field.colors.muted) }
        Spacer(Modifier.height(4.dp))
        Text(title, style = Field.type.titleLarge, color = Field.colors.ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(body, style = Field.type.bodyMedium, color = Field.colors.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(8.dp))
            action()
        }
    }
}

@Composable
fun Shimmer(modifier: Modifier = Modifier) {
    val still = rememberReducedMotion()
    val shift by rememberInfiniteTransition(label = "shimmer").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "shift")
    val low = Field.colors.raised
    val high = Field.colors.line
    Canvas(modifier.background(low)) {
        if (!still) {
            val x = size.width * (shift * 2.2f - 0.6f)
            drawRect(Brush.linearGradient(listOf(Color.Transparent, high.copy(alpha = 0.7f), Color.Transparent), Offset(x - size.width * 0.35f, 0f), Offset(x + size.width * 0.35f, size.height)))
        }
    }
}

/** Digits roll when a number changes, the way a fuel pump does. */
@Composable
fun RollingNumber(value: Int, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = Field.type.headlineMedium, color: Color = Field.colors.ink) {
    AnimatedContent(
        value, modifier, label = "roll",
        transitionSpec = {
            val up = if (targetState > initialState) 1 else -1
            (slideInVertically(Motion.enter()) { it * up } + fadeIn()) togetherWith (slideOutVertically(Motion.exit()) { -it * up } + fadeOut())
        },
    ) { Text(it.toString(), style = style.steady(), color = color) }
}

// ---------------------------------------------------------------- signals

/** One signal's score. The bar fills on arrival; the tick is the score the camera needed. */
@Composable
fun SignalBar(label: String, score: Double?, modifier: Modifier = Modifier, needed: Double? = null, delayMs: Int = 0, missing: String = "Not available") {
    val fill = remember { Animatable(0f) }
    LaunchedEffect(score) { fill.animateTo(score?.toFloat() ?: 0f, tween(Motion.SLOW, delayMs, Motion.Out)) }
    val color = when {
        score == null -> Field.colors.muted
        score >= 0.8 -> Field.colors.confirm
        score >= 0.6 -> Field.colors.accent
        else -> Field.colors.reject
    }
    val track = Field.colors.line.copy(alpha = 0.7f)
    val tick = Field.colors.ink
    Column(
        modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = "$label: ${score?.let(::percent) ?: missing}" + if (needed != null) ", needed ${percent(needed)}" else ""
        },
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(label, style = Field.type.labelMedium, color = Field.colors.ink)
            Text(score?.let(::percent) ?: missing, style = Field.type.labelMedium.steady(), color = if (score == null) Field.colors.muted else color)
        }
        Canvas(Modifier.fillMaxWidth().padding(top = 6.dp).height(12.dp)) {
            val h = 6.dp.toPx()
            val y = (size.height - h) / 2
            val r = CornerRadius(h / 2)
            drawRoundRect(track, Offset(0f, y), Size(size.width, h), r)
            if (fill.value > 0.01f) drawRoundRect(color, Offset(0f, y), Size(size.width * fill.value, h), r)
            if (needed != null) drawRoundRect(tick, Offset(size.width * needed.toFloat() - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height), CornerRadius(1.dp.toPx()))
        }
    }
}

// ---------------------------------------------------------------- arrival window

/** The road to the next camera, laid flat: the amber band is when the car should arrive, the bead is now. */
@Composable
fun ArrivalTrack(window: ArrivalWindow, modifier: Modifier = Modifier) {
    val now = rememberNow(0)
    val c = Field.colors
    Canvas(modifier.fillMaxWidth().height(22.dp)) {
        val v = window.at(now.value)
        val pad = 7.dp.toPx()
        val w = size.width - pad * 2
        val y = size.height / 2
        val h = 6.dp.toPx()
        val r = CornerRadius(h / 2)
        val open = v.phase == WindowPhase.OPEN
        drawRoundRect(c.line, Offset(pad, y - h / 2), Size(w, h), r)
        drawRoundRect(if (open) c.time else c.time.copy(alpha = 0.45f), Offset(pad + w * v.opensAt, y - h / 2), Size(w * (1 - v.opensAt), h), r)
        val x = pad + w * v.progress
        if (open) drawCircle(c.time.copy(alpha = 0.25f), 11.dp.toPx(), Offset(x, y))
        drawCircle(c.surface, 7.dp.toPx(), Offset(x, y))
        drawCircle(if (open) c.time else c.ink, 5.dp.toPx(), Offset(x, y))
    }
}

/** "Opens in 0:12" or "Closes in 0:31". */
@Composable
fun WindowCountdown(window: ArrivalWindow, modifier: Modifier = Modifier, big: Boolean = false) {
    val now by rememberNow(1_000)
    val v = window.at(now)
    val open = v.phase == WindowPhase.OPEN
    val words = when (v.phase) {
        WindowPhase.APPROACHING -> "Could arrive in"
        WindowPhase.OPEN -> "Due now, closes in"
        WindowPhase.CLOSED -> "Window closed"
    }
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text(words, style = Field.type.labelSmall, color = Field.colors.muted)
        if (v.phase != WindowPhase.CLOSED) {
            Text(countdown(v.remainingMs), style = if (big) Field.type.displaySmall else Field.type.headlineSmall, color = if (open) Field.colors.time else Field.colors.ink)
        }
    }
}

// ---------------------------------------------------------------- connection

/** Silent while live. Speaks up only when the officer is looking at saved data. */
@Composable
fun ConnectionStrip(connection: Connection, waiting: Int, onRetry: () -> Unit, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    val visible = connection is Connection.Offline || connection == Connection.SignedOut
    AnimatedVisibility(visible, modifier, enter = expandVertically(Motion.enter()) + fadeIn(), exit = shrinkVertically(Motion.exit()) + fadeOut()) {
        val out = connection == Connection.SignedOut
        Row(Modifier.fillMaxWidth().background(Field.colors.raised).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (out) Glyphs.Lock else Glyphs.Offline, null, Modifier.size(18.dp), tint = Field.colors.ink)
            Spacer(Modifier.width(10.dp))
            val text = when {
                out -> "Your session has ended. Showing saved data."
                waiting > 0 -> "Offline. $waiting ${if (waiting == 1) "change" else "changes"} will be sent when you're back."
                else -> "Offline. Showing saved data."
            }
            Text(text, Modifier.weight(1f).padding(vertical = 14.dp), style = Field.type.bodySmall, color = Field.colors.ink)
            TextAction(if (out) "Sign in" else "Try now", if (out) onSignIn else onRetry)
        }
    }
}

/** Says where the sightings come from, so practice data is never taken for the real thing. */
@Composable
fun SourceStrip(source: DataSource, server: String, modifier: Modifier = Modifier, onConnect: (() -> Unit)? = null) {
    val (icon, text) = when (source) {
        DataSource.DEMO -> Glyphs.Phone to "Demo data, made on this phone. No gateway is used."
        DataSource.SIMULATED -> Glyphs.Radio to "Gateway $server, sending simulated traffic"
        DataSource.CAMERAS -> Glyphs.Cctv to "Gateway $server, sending camera sightings"
        DataSource.UNKNOWN -> return
    }
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(15.dp), tint = Field.colors.muted)
        Text(text, Modifier.weight(1f).padding(start = 8.dp), style = Field.type.bodySmall, color = Field.colors.muted)
        if (source == DataSource.DEMO && onConnect != null) TextAction("Use a gateway", onConnect)
    }
}

@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Field.colors.accent) {
    Box(modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick).defaultMinSize(minHeight = 48.dp).padding(horizontal = 12.dp), Alignment.Center) {
        Text(text, style = Field.type.labelMedium, color = color)
    }
}

/** A dot that breathes while the stream is open. */
@Composable
fun LiveDot(connection: Connection, modifier: Modifier = Modifier) {
    val live = connection == Connection.Live
    val color by animateColorAsState(if (live) Field.colors.confirm else Field.colors.muted, label = "dot")
    val still = rememberReducedMotion()
    val pulse by rememberInfiniteTransition(label = "live").animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "pulse")
    Canvas(modifier.size(18.dp)) {
        if (live && !still) drawCircle(color.copy(alpha = 0.45f * (1 - pulse)), size.minDimension / 2 * (0.4f + 0.6f * pulse))
        drawCircle(color, 4.dp.toPx())
    }
}

@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().height(60.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) GlyphButton(Glyphs.Back, "Back", onBack) else Spacer(Modifier.width(10.dp))
        Text(title, Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, style = Field.type.headlineSmall, color = Field.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}
