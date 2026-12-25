package pk.savte.field.ui.sighting

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pk.savte.field.data.repo.FieldRepository
import pk.savte.field.di.AppContainer
import pk.savte.field.domain.logic.Confidence
import pk.savte.field.domain.logic.Permissions
import pk.savte.field.domain.logic.ago
import pk.savte.field.domain.logic.percent
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.Sighting
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.Verdict
import pk.savte.field.domain.repo.UserError
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.components.Choice
import pk.savte.field.ui.components.EmptyState
import pk.savte.field.ui.components.EvidenceImage
import pk.savte.field.ui.components.Fact
import pk.savte.field.ui.components.FieldButton
import pk.savte.field.ui.components.FieldInput
import pk.savte.field.ui.components.GlyphButton
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.components.NumberPlate
import pk.savte.field.ui.components.Panel
import pk.savte.field.ui.components.SectionTitle
import pk.savte.field.ui.components.SignalBar
import pk.savte.field.ui.components.StatusTag
import pk.savte.field.ui.components.TextAction
import pk.savte.field.ui.components.rememberNow
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.Motion
import pk.savte.field.ui.travels
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class SightingViewModel(private val id: String, private val c: AppContainer) : ViewModel() {
    data class State(val loading: Boolean = true, val sighting: Sighting? = null, val target: Target? = null, val map: MapPack? = null)
    data class Undo(val changeId: Long, val verdict: Verdict)

    val state = c.sightings.sighting(id).flatMapLatest { s ->
        combine(if (s == null) flowOf(null) else c.targets.target(s.targetId), c.map.map()) { t, m -> State(false, s, t, m) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), State())

    private val undoable = MutableStateFlow<Undo?>(null)
    val undo = undoable.asStateFlow()
    private val message = MutableStateFlow<String?>(null)
    val problem = message.asStateFlow()

    fun decide(verdict: Verdict, note: String) {
        viewModelScope.launch {
            try {
                val here = if (c.settings.settings.value.attachLocation) c.location.last() else null
                undoable.value = Undo(c.sightings.decide(id, verdict, note, here), verdict)
                message.value = null
            } catch (e: UserError) {
                message.value = e.message
            }
        }
    }

    fun takeBack() {
        val u = undoable.value ?: return
        undoable.value = null
        viewModelScope.launch { if (!c.sightings.undo(u.changeId)) message.value = "Too late to undo: the decision has been sent." }
    }

    fun undoExpired() {
        undoable.value = null
    }
}

private val QuickNotes = mapOf(
    Verdict.CONFIRMED to listOf("Seen in person", "Plate matches", "Marks match"),
    Verdict.REJECTED to listOf("Different plate", "Different model", "Different colour"),
    Verdict.FLAGGED to listOf("Image unclear", "Needs a closer look"),
)

@Composable
fun SightingScreen(id: String, onBack: () -> Unit, onTarget: (String) -> Unit) {
    val c = LocalContainer.current
    val model = viewModel(key = id) { SightingViewModel(id, c) }
    val state by model.state.collectAsStateWithLifecycle()
    val undo by model.undo.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val session by c.session.session.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(id) { (context.applicationContext as pk.savte.field.FieldApp).notifier.clear(id) }

    val s = state.sighting
    if (s == null) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            GlyphButton(Glyphs.Back, "Back", onBack, Modifier.padding(6.dp))
            if (!state.loading) EmptyState(Glyphs.Cctv, "This sighting is no longer saved", "Older sightings are cleared from the phone. The gateway still has the record.")
        }
        return
    }
    val target = state.target
    var note by rememberSaveable(id) { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(Field.colors.road)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            EvidencePager(s, onBack)
            Column(Modifier.widthIn(max = 640.dp).padding(horizontal = 20.dp)) {
                Header(s, target, state.map) { onTarget(s.targetId) }
                PlateCheck(s, target)
                if (s.automatic) {
                    Text(
                        "No one had to decide: the appearance is ${percent(s.signals.appearance)} and the plate is exact. Flag it if something looks wrong.",
                        Modifier.padding(top = 14.dp), style = Field.type.bodyMedium, color = Field.colors.muted,
                    )
                }
                SectionTitle("How well it matches", trailing = "${percent(s.confidence)} overall")
                Panel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) {
                        SignalBar("Appearance", s.signals.appearance, needed = s.threshold)
                        SignalBar("Number plate", s.signals.plate, delayMs = 70, missing = if (target?.plateReliable == false) "Plate not trusted" else "Not read")
                        SignalBar("Vehicle type", s.signals.type, delayMs = 140)
                        SignalBar("Arrival time", s.signals.timing, delayMs = 210, missing = "No window was open")
                        Text(
                            if (s.withinWindow) "It arrived when expected, so ${percent(s.threshold)} appearance was enough here instead of ${percent(Confidence.SEARCH_THRESHOLD)}."
                            else "The mark on the first bar is the ${percent(s.threshold)} a camera needs to report a vehicle.",
                            style = Field.type.bodySmall, color = Field.colors.muted,
                        )
                    }
                }
                if (target != null && target.marks.isNotBlank()) {
                    SectionTitle("Look for")
                    Text(target.marks, style = Field.type.bodyLarge, color = Field.colors.ink)
                }
                Spacer(Modifier.height(28.dp))
            }
        }
        val user = session?.user
        Dock(s, undo, problem, note, { note = it }, canDecide = user != null && Permissions.canDecide(user, s), onDecide = { v -> model.decide(v, note) }, onUndo = model::takeBack, onUndoExpired = model::undoExpired)
    }
}

@Composable
private fun EvidencePager(s: Sighting, onBack: () -> Unit) {
    // The crop comes first: it is what the feed showed, and what the officer has to judge.
    val shots = remember(s.evidence) { s.evidence.reversed().map { it.url to it.label }.ifEmpty { listOf(null to "Vehicle crop", null to "Full frame") } }
    val pager = rememberPagerState { shots.size }
    Box(Modifier.fillMaxWidth().travels("evidence-${s.id}").clip(RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp))) {
        HorizontalPager(pager, Modifier.fillMaxWidth()) { page ->
            EvidenceImage(shots[page].first, s.body, s.color, s.plateGuess, tight = page == 0, Modifier.fillMaxWidth().aspectRatio(1.35f))
        }
        GlyphButton(Glyphs.Back, "Back", onBack, Modifier.statusBarsPadding().padding(8.dp), tint = Color(0xFFEAF1F0), fill = Color(0xB30C1013))
        Row(
            Modifier.align(Alignment.BottomStart).padding(14.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xB30C1013)).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(shots[pager.currentPage].second, style = Field.type.labelMedium, color = Color(0xFFEAF1F0))
            Spacer(Modifier.width(10.dp))
            repeat(shots.size) { i ->
                val on by animateFloatAsState(if (i == pager.currentPage) 1f else 0.35f, label = "page")
                Box(Modifier.padding(start = 4.dp).size(7.dp).clip(CircleShape).background(Color(0xFFEAF1F0).copy(alpha = on)))
            }
        }
    }
}

@Composable
private fun Header(s: Sighting, target: Target?, map: MapPack?, onTarget: () -> Unit) {
    val now by rememberNow()
    val clock = remember { DateFormat.getTimeInstance(DateFormat.MEDIUM) }
    Column(Modifier.padding(top = 18.dp)) {
        StatusTag(s)
        Text(target?.label ?: "Unknown target", Modifier.padding(top = 8.dp), style = Field.type.headlineLarge, color = Field.colors.ink)
        Text("${map?.cameraName(s.cameraId) ?: s.cameraId} at ${clock.format(Date(s.seenAt))}, ${ago(now - s.seenAt)}", style = Field.type.bodyMedium, color = Field.colors.muted)
        TextAction("Open target", onTarget, Modifier.offset(x = (-12).dp))
    }
}

@Composable
private fun PlateCheck(s: Sighting, target: Target?) {
    Panel(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                    Text("Camera read", style = Field.type.labelSmall, color = Field.colors.muted)
                    NumberPlate(s.plateGuess, expected = target?.plate, size = 24.sp)
                }
                Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                    Text("Target", style = Field.type.labelSmall, color = Field.colors.muted)
                    if (target?.plate.isNullOrBlank()) Text("Plate unknown", style = Field.type.bodyMedium, color = Field.colors.ink) else NumberPlate(target!!.plate, size = 24.sp)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(18.dp)) {
                Fact("Seen", "${s.color.label} ${s.body.label.lowercase()}")
                if (target != null) Fact("Wanted", target.vehicle)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyphs.Eye, null, Modifier.size(18.dp), tint = Field.colors.accent)
                Text(Confidence.advice(s.signals), Modifier.padding(start = 10.dp), style = Field.type.bodyMedium, color = Field.colors.ink)
            }
        }
    }
}

private enum class DockMode { ASK, UNDO, SETTLED }

/** One tap decides. The verdict stays on the phone for six seconds, so a slip can be taken back before anyone sees it. */
@Composable
private fun Dock(
    s: Sighting, undo: SightingViewModel.Undo?, problem: String?, note: String, onNote: (String) -> Unit, canDecide: Boolean,
    onDecide: (Verdict) -> Unit, onUndo: () -> Unit, onUndoExpired: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val focus = LocalFocusManager.current
    var reopen by rememberSaveable(s.id) { mutableStateOf(false) }
    var writing by rememberSaveable(s.id) { mutableStateOf(false) }
    val mode = when {
        undo != null -> DockMode.UNDO
        s.status == SightingStatus.PENDING || (canDecide && (reopen || s.status == SightingStatus.FLAGGED)) -> DockMode.ASK
        else -> DockMode.SETTLED
    }
    fun choose(v: Verdict) {
        focus.clearFocus()
        haptics.performHapticFeedback(if (v == Verdict.REJECTED) HapticFeedbackType.Reject else HapticFeedbackType.Confirm)
        reopen = false
        writing = false
        onDecide(v)
    }
    Column(Modifier.fillMaxWidth().background(Field.colors.surface).imePadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Field.colors.line))
        if (problem != null) Text(problem, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp), style = Field.type.bodyMedium, color = Field.colors.reject)
        AnimatedContent(
            mode, Modifier.widthIn(max = 640.dp), label = "dock",
            transitionSpec = { (slideInVertically(Motion.settle()) { it / 2 } + fadeIn()) togetherWith (slideOutVertically(Motion.exit()) { it / 2 } + fadeOut()) },
        ) { m ->
            when (m) {
                DockMode.ASK -> Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
                    if (writing) {
                        FieldInput(note, onNote, "Note", placeholder = "Anything the next person should know", singleLine = false)
                        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                            QuickNotes.values.flatten().forEach { q ->
                                Choice(q, q in note, { onNote(if (q in note) note.replace(q, "").trim(' ', '.') else listOf(note.trim(), q).filter { it.isNotEmpty() }.joinToString(". ")) })
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        FieldButton("Reject", { choose(Verdict.REJECTED) }, Modifier.weight(1f), Glyphs.Close, Field.colors.reject, Field.colors.onVerdict, height = 58.dp)
                        FieldButton("Confirm", { choose(Verdict.CONFIRMED) }, Modifier.weight(1f), Glyphs.Check, Field.colors.confirm, Field.colors.onVerdict, height = 58.dp)
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        TextAction(if (writing) "Hide note" else if (note.isBlank()) "Add a note" else "Edit note", { writing = !writing })
                        TextAction("Flag for a second look", { choose(Verdict.FLAGGED) }, color = Field.colors.flag)
                    }
                }
                DockMode.UNDO -> UndoBar(undo, onUndo, onUndoExpired)
                DockMode.SETTLED -> Settled(s, canDecide, { reopen = true }) { choose(Verdict.FLAGGED) }
            }
        }
    }
}

@Composable
private fun UndoBar(undo: SightingViewModel.Undo?, onUndo: () -> Unit, onExpired: () -> Unit) {
    val left = remember { Animatable(1f) }
    LaunchedEffect(undo?.changeId) {
        if (undo != null) {
            left.snapTo(1f)
            left.animateTo(0f, tween(FieldRepository.UNDO_MS.toInt() - 300, easing = LinearEasing))
            onExpired()
        }
    }
    val verdict = undo?.verdict ?: Verdict.CONFIRMED
    val color = Field.colors.of(verdict.status)
    val track = Field.colors.line
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                drawCircle(track, style = Stroke(3.dp.toPx()))
                drawArc(color, -90f, 360f * left.value, false, Offset.Zero, Size(size.width, size.height), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            }
            Icon(if (verdict == Verdict.CONFIRMED) Glyphs.Check else if (verdict == Verdict.REJECTED) Glyphs.Close else Glyphs.Flag, null, Modifier.size(20.dp), tint = color)
        }
        Text(verdict.status.label, Modifier.weight(1f).padding(start = 14.dp), style = Field.type.titleLarge, color = Field.colors.ink)
        FieldButton("Undo", onUndo, quiet = true, height = 48.dp)
    }
}

@Composable
private fun Settled(s: Sighting, canChange: Boolean, onChange: () -> Unit, onQuestion: () -> Unit) {
    val clock = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(if (s.automatic) "Confirmed automatically" else s.status.label, s.decidedBy?.takeIf { !s.automatic }?.let { "by $it" }, s.decidedAt?.let { "at ${clock.format(Date(it))}" }).joinToString(" "),
                style = Field.type.titleSmall, color = Field.colors.of(s.status),
            )
            val below = listOfNotNull(s.note.takeIf { it.isNotBlank() }, "Waiting to be sent".takeIf { s.unsynced }).joinToString(". ")
            if (below.isNotEmpty()) Text(below, style = Field.type.bodySmall, color = Field.colors.muted)
        }
        if (canChange) TextAction("Change", onChange) else if (Permissions.canQuestion(s)) TextAction("Flag it", onQuestion, color = Field.colors.flag)
    }
}
