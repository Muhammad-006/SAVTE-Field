package pk.savte.field.ui.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import pk.savte.field.data.session.PinResult
import pk.savte.field.domain.logic.PinLockout
import pk.savte.field.domain.logic.countdown
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.components.TextAction
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.Motion

private const val PIN_LENGTH = 4

/** Used at first sign-in and from Settings. Asks twice, because a mistyped new PIN locks people out. */
@Composable
fun CreatePinScreen(onDone: () -> Unit = {}, onCancel: (() -> Unit)? = null) {
    val container = LocalContainer.current
    var first by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var wrong by remember { mutableIntStateOf(0) }
    PinPad(
        title = if (first == null) "Choose a 4-digit PIN" else "Enter it once more",
        message = problem ?: "It locks this app when you put the phone down.", isProblem = problem != null, shakes = wrong,
        action = if (onCancel != null) "Cancel" else null, onAction = { onCancel?.invoke() },
    ) { pin ->
        when {
            first == null && PinLockout.isWeak(pin) -> {
                problem = "That PIN is easy to guess. Avoid repeats and runs like 1234."
                wrong++
            }
            first == null -> {
                first = pin
                problem = null
            }
            first != pin -> {
                first = null
                problem = "The two PINs were different. Choose one again."
                wrong++
            }
            else -> {
                container.pin.create(pin)
                onDone()
            }
        }
    }
}

@Composable
fun UnlockScreen() {
    val container = LocalContainer.current
    var message by remember { mutableStateOf<String?>(null) }
    var wrong by remember { mutableIntStateOf(0) }
    var waitUntil by remember { mutableLongStateOf(0L) }
    var left by remember { mutableLongStateOf(0L) }
    var forgot by remember { mutableStateOf(false) }
    LaunchedEffect(waitUntil) {
        while (true) {
            left = waitUntil - System.currentTimeMillis()
            if (left <= 0) break
            delay(250)
        }
        if (waitUntil > 0) message = null
    }
    val user = container.session.session.value?.user
    PinPad(
        title = "Enter your PIN", message = if (left > 0) "Too many wrong tries. Wait ${countdown(left)}." else message ?: user?.displayName.orEmpty(),
        isProblem = left > 0 || message != null, shakes = wrong, enabled = left <= 0, action = "Forgot PIN", onAction = { forgot = true },
    ) { pin ->
        when (val r = container.pin.unlock(pin)) {
            PinResult.Right -> Unit
            is PinResult.Wrong -> {
                wrong++
                message = "Wrong PIN. ${r.triesLeft} ${if (r.triesLeft == 1) "try" else "tries"} left."
            }
            is PinResult.Wait -> {
                wrong++
                waitUntil = r.untilMs
            }
        }
    }
    if (forgot) {
        AlertDialog(
            onDismissRequest = { forgot = false }, containerColor = Field.colors.surface, titleContentColor = Field.colors.ink, textContentColor = Field.colors.muted,
            title = { Text("Sign out to reset the PIN?") },
            text = { Text("You'll need your username and password again. Decisions that have not been sent yet will be lost.") },
            confirmButton = {
                TextAction("Sign out", {
                    forgot = false
                    // Runs in the app's scope: this screen disappears as soon as the session ends.
                    container.scope.launch {
                        container.session.signOut()
                        container.pin.forget()
                    }
                }, color = Field.colors.reject)
            },
            dismissButton = { TextAction("Keep trying", { forgot = false }) },
        )
    }
}

@Composable
private fun PinPad(
    title: String, message: String, isProblem: Boolean, shakes: Int, enabled: Boolean = true, action: String? = null, onAction: () -> Unit = {}, onPin: suspend (String) -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val shake = remember { Animatable(0f) }
    LaunchedEffect(shakes) {
        if (shakes > 0) {
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            shake.animateTo(0f, keyframes { durationMillis = 380; -18f at 50; 16f at 120; -11f at 190; 7f at 260; -3f at 320 })
        }
    }
    fun press(digit: Char) {
        if (!enabled || checking || pin.length >= PIN_LENGTH) return
        haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
        pin += digit
        if (pin.length == PIN_LENGTH) {
            checking = true
            scope.launch {
                delay(110) // Lets the last dot fill before the answer.
                onPin(pin)
                pin = ""
                checking = false
            }
        }
    }
    Column(
        Modifier.fillMaxSize().background(Field.colors.road).systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        AnimatedContent(title, label = "title") { Text(it, style = Field.type.headlineLarge, color = Field.colors.ink, textAlign = TextAlign.Center) }
        Text(
            message, Modifier.padding(top = 8.dp).height(48.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = Field.type.bodyMedium,
            color = if (isProblem) Field.colors.reject else Field.colors.muted, textAlign = TextAlign.Center,
        )
        Row(
            Modifier.padding(vertical = 22.dp).offset { IntOffset(shake.value.dp.roundToPx(), 0) }.clearAndSetSemantics { contentDescription = "${pin.length} of $PIN_LENGTH digits entered" },
            Arrangement.spacedBy(18.dp),
        ) {
            repeat(PIN_LENGTH) { i ->
                val on = i < pin.length
                val scale by animateFloatAsState(if (on) 1f else 0.62f, Motion.settle(), label = "dot")
                val color by animateColorAsState(if (on) Field.colors.accent else Field.colors.line, label = "dotColor")
                Box(Modifier.size(20.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape).background(color))
            }
        }
        listOf("123", "456", "789").forEach { row -> Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(20.dp)) { row.forEach { d -> Key(d.toString(), enabled) { press(d) } } } }
        Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(20.dp)) {
            Spacer(Modifier.size(76.dp))
            Key("0", enabled) { press('0') }
            Box(Modifier.size(76.dp).clip(CircleShape).clickable(enabled = pin.isNotEmpty() && !checking, role = Role.Button) { pin = pin.dropLast(1) }.semantics { contentDescription = "Delete" }, Alignment.Center) {
                Icon(Glyphs.Backspace, null, Modifier.size(26.dp), tint = if (pin.isEmpty()) Field.colors.line else Field.colors.ink)
            }
        }
        if (action != null) TextAction(action, onAction, Modifier.padding(top = 14.dp))
    }
}

@Composable
private fun Key(text: String, enabled: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val fill by animateColorAsState(if (down) Field.colors.accent.copy(alpha = 0.35f) else Field.colors.surface, label = "key")
    Box(Modifier.size(76.dp).clip(CircleShape).background(fill).clickable(source, null, enabled = enabled, role = Role.Button, onClick = onClick), Alignment.Center) {
        Text(text, style = Field.type.headlineLarge, color = if (enabled) Field.colors.ink else Field.colors.muted)
    }
}
