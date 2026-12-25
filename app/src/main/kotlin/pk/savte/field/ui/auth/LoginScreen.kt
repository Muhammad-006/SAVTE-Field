package pk.savte.field.ui.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pk.savte.field.data.session.SettingsStore
import pk.savte.field.domain.model.BodyType
import pk.savte.field.domain.model.VehicleColor
import pk.savte.field.domain.repo.SessionRepository
import pk.savte.field.domain.repo.UserError
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.components.FieldButton
import pk.savte.field.ui.components.FieldInput
import pk.savte.field.ui.components.GlyphButton
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.components.TopBar
import pk.savte.field.ui.components.vehicle
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.rememberReducedMotion

class LoginViewModel(private val sessions: SessionRepository, private val settings: SettingsStore) : ViewModel() {
    data class State(val server: String, val username: String, val password: String = "", val busy: Boolean = false, val problem: String? = null, val done: Boolean = false) {
        val ready get() = server.isNotBlank() && username.isNotBlank() && password.isNotEmpty() && !busy
    }

    private val mutable = MutableStateFlow(settings.settings.value.let { State(it.lastServer, it.lastUsername) })
    val state = mutable.asStateFlow()

    fun edit(change: (State) -> State) = mutable.update { change(it).copy(problem = null) }

    fun signIn() {
        val s = mutable.value
        if (!s.ready) return
        run {
            sessions.signIn(s.server, s.username, s.password)
            settings.update { it.copy(lastServer = s.server.trim(), lastUsername = s.username.trim()) }
        }
    }

    fun demo(operator: Boolean) = run { sessions.startDemo(operator) }

    private fun run(block: suspend () -> Unit) {
        mutable.update { it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            try {
                block()
                mutable.update { it.copy(busy = false, password = "", done = true) }
            } catch (e: UserError) {
                mutable.update { it.copy(busy = false, problem = e.message) }
            }
        }
    }
}

@Composable
fun LoginScreen(returning: Boolean = false, onDone: () -> Unit = {}) {
    val container = LocalContainer.current
    val model = viewModel { LoginViewModel(container.session, container.settings) }
    val s by model.state.collectAsStateWithLifecycle()
    val demo = remember { container.session.session.value?.demo == true }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    if (returning && s.done) androidx.compose.runtime.LaunchedEffect(Unit) { onDone() }

    Column(Modifier.fillMaxSize().background(Field.colors.road).imePadding().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        if (returning) {
            TopBar(if (demo) "Connect to a gateway" else "Sign in again", onDone, Modifier.statusBarsPadding())
        } else {
            NightRoad(Modifier.fillMaxWidth().height(260.dp))
        }
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(horizontal = 22.dp)) {
            if (!returning) {
                Text("SAVTE Field", style = Field.type.displayMedium, color = Field.colors.ink)
                Text("Sightings from the command node, decided by you.", Modifier.padding(top = 2.dp, bottom = 22.dp), style = Field.type.bodyLarge, color = Field.colors.muted)
            }
            FieldInput(
                s.server, { v -> model.edit { it.copy(server = v) } }, "Gateway address", placeholder = "192.168.1.20:8000", hint = "The gateway prints it when it starts",
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            )
            Spacer(Modifier.height(8.dp))
            FieldInput(
                s.username, { v -> model.edit { it.copy(username = v) } }, "Username", keyboard = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            )
            Spacer(Modifier.height(8.dp))
            FieldInput(
                s.password, { v -> model.edit { it.copy(password = v) } }, "Password", keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                actions = KeyboardActions(onGo = { model.signIn() }), transform = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = { GlyphButton(if (showPassword) Glyphs.EyeOff else Glyphs.Eye, if (showPassword) "Hide password" else "Show password", { showPassword = !showPassword }, tint = Field.colors.muted) },
            )
            AnimatedVisibility(s.problem != null) {
                Text(s.problem.orEmpty(), Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = Field.type.bodyMedium, color = Field.colors.reject)
            }
            FieldButton("Sign in", model::signIn, Modifier.fillMaxWidth().padding(top = 18.dp), enabled = s.ready || s.busy, busy = s.busy)
            if (!returning) {
                Text("No gateway nearby? Try the app with simulated traffic, running on this phone.", Modifier.padding(top = 28.dp, bottom = 10.dp), style = Field.type.bodyMedium, color = Field.colors.muted)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    FieldButton("Demo as officer", { model.demo(false) }, Modifier.weight(1f), quiet = true, enabled = !s.busy)
                    FieldButton("As operator", { model.demo(true) }, Modifier.weight(1f), quiet = true, enabled = !s.busy)
                }
            }
            Spacer(Modifier.systemBarsPadding().height(20.dp))
        }
    }
}

/** One car passing under sodium lamps. The lamps brighten as it goes by, which is the app's whole idea. */
@Composable
private fun NightRoad(modifier: Modifier) {
    val still = rememberReducedMotion()
    val t by rememberInfiniteTransition(label = "road").animateFloat(0f, 1f, infiniteRepeatable(tween(9_000, easing = LinearEasing)), label = "car")
    val c = Field.colors
    Canvas(modifier) {
        val drive = if (still) 0.5f else t
        val roadY = size.height * 0.74f
        drawRect(Brush.verticalGradient(listOf(Color(0xFF0A151A), Color(0xFF1B3440)), endY = roadY))
        drawRect(Color(0xFF263238), Offset(0f, roadY), androidx.compose.ui.geometry.Size(size.width, size.height - roadY))
        val carW = 104.dp.toPx()
        val carX = -carW + drive * (size.width + carW * 2)
        val poles = 4
        for (i in 0 until poles) {
            val x = size.width * (i + 0.5f) / poles
            val near = (1f - kotlin.math.abs(carX + carW / 2 - x) / (size.width / poles)).coerceIn(0f, 1f)
            val top = size.height * 0.27f
            val cone = Path().apply {
                moveTo(x, top)
                lineTo(x - 58.dp.toPx(), roadY + 26.dp.toPx())
                lineTo(x + 58.dp.toPx(), roadY + 26.dp.toPx())
                close()
            }
            drawPath(cone, Brush.verticalGradient(listOf(Color(0xFFFFB238).copy(alpha = 0.10f + 0.42f * near), Color.Transparent), top, roadY + 26.dp.toPx()))
            drawLine(Color(0xFF3D535D), Offset(x, top), Offset(x, roadY), 3.dp.toPx())
            drawCircle(Color(0xFFFFB238).copy(alpha = 0.55f + 0.45f * near), 5.dp.toPx(), Offset(x, top))
        }
        val dash = 34.dp.toPx()
        var x = 0f
        while (x < size.width) {
            drawRect(Color(0xFFB8C2C2).copy(alpha = 0.55f), Offset(x, roadY + 40.dp.toPx()), androidx.compose.ui.geometry.Size(dash * 0.55f, 3.dp.toPx()))
            x += dash
        }
        // Mirrored so the car faces the way it drives.
        translate(carX, roadY - carW * 0.30f) {
            drawContext.canvas.save()
            drawContext.transform.scale(-1f, 1f, Offset(carW / 2, 0f))
            vehicle(BodyType.SEDAN, VehicleColor.WHITE, carW, Color.Transparent)
            drawContext.canvas.restore()
        }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, c.road), size.height * 0.86f, size.height))
    }
}
