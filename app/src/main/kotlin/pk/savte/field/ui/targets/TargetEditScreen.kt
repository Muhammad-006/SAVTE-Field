package pk.savte.field.ui.targets

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pk.savte.field.domain.logic.TargetValidator
import pk.savte.field.domain.model.BodyType
import pk.savte.field.domain.model.Priority
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.VehicleColor
import pk.savte.field.domain.repo.TargetRepository
import pk.savte.field.platform.PhotoFiles
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.components.Choice
import pk.savte.field.ui.components.FieldButton
import pk.savte.field.ui.components.FieldInput
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.components.NumberPlate
import pk.savte.field.ui.components.SectionTitle
import pk.savte.field.ui.components.TextAction
import pk.savte.field.ui.components.TopBar
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.PlateStyle
import java.util.UUID

class TargetEditViewModel(private val editing: String?, private val targets: TargetRepository) : ViewModel() {
    data class State(val target: Target, val newPhoto: String? = null, val checked: Boolean = false, val touched: Boolean = false, val saved: Boolean = false, val problem: String? = null) {
        val hasPhoto get() = newPhoto != null || target.photo != null
        val problems get() = if (checked) TargetValidator.check(target, hasPhoto) else TargetValidator.Problems()
    }

    private val mutable = MutableStateFlow(State(Target(id = editing ?: UUID.randomUUID().toString(), label = "")))
    val state = mutable.asStateFlow()

    init {
        if (editing != null) viewModelScope.launch { targets.target(editing).first()?.let { t -> mutable.update { if (it.touched) it else it.copy(target = t) } } }
    }

    fun edit(change: (Target) -> Target) = mutable.update { it.copy(target = change(it.target), touched = true) }

    fun usePhoto(context: Context, uri: Uri) {
        viewModelScope.launch {
            val path = withContext(Dispatchers.IO) { PhotoFiles.keep(context, uri) }
            mutable.update { if (path == null) it.copy(problem = "That picture couldn't be opened. Try another one.") else it.copy(newPhoto = path, touched = true, problem = null) }
        }
    }

    fun dropPhoto() = mutable.update { it.copy(newPhoto = null) }

    fun save() {
        mutable.update { it.copy(checked = true) }
        val s = mutable.value
        if (!s.problems.none) return
        viewModelScope.launch {
            targets.save(s.target, s.newPhoto)
            mutable.update { it.copy(saved = true) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TargetEditScreen(editing: String?, onBack: () -> Unit) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val model = viewModel(key = "edit-$editing") { TargetEditViewModel(editing, c.targets) }
    val s by model.state.collectAsStateWithLifecycle()
    var camera by rememberSaveable { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    LaunchedEffect(s.saved) { if (s.saved) onBack() }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) model.usePhoto(context, uri) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        camera = ok
        denied = !ok
    }
    val leave = { if (s.touched && !s.saved) leaving = true else onBack() }
    BackHandler(enabled = !camera) { leave() }

    if (camera) {
        BackHandler { camera = false }
        CameraScreen(onPhoto = { camera = false; model.usePhoto(context, it) }, onClose = { camera = false })
        return
    }
    val t = s.target
    val p = s.problems
    Column(Modifier.fillMaxSize().background(Field.colors.road).statusBarsPadding().imePadding()) {
        TopBar(if (editing == null) "New target" else "Edit target", leave)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 640.dp)) {
                TargetPicture(t.copy(photo = s.newPhoto ?: t.photo), Modifier.fillMaxWidth().aspectRatio(1.9f).clip(RoundedCornerShape(18.dp)))
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
                    FieldButton("Take photo", {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera = true else permission.launch(Manifest.permission.CAMERA)
                    }, Modifier.weight(1f), Glyphs.Camera, quiet = true, height = 48.dp)
                    FieldButton("From gallery", { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.weight(1f), Glyphs.Image, quiet = true, height = 48.dp)
                }
                if (s.newPhoto != null) TextAction("Don't use this photo", model::dropPhoto)
                val photoProblem = s.problem ?: if (denied) "The camera needs your permission. You can allow it in the phone's settings, or pick a photo from the gallery." else null
                if (photoProblem != null) Text(photoProblem, Modifier.padding(top = 8.dp), style = Field.type.bodySmall, color = Field.colors.reject)

                Spacer(Modifier.height(18.dp))
                FieldInput(t.label, { v -> model.edit { it.copy(label = v.take(60)) } }, "Name", placeholder = "White Corolla, stolen", problem = p.label, keyboard = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next))
                Spacer(Modifier.height(8.dp))
                FieldInput(
                    t.plate, { v -> model.edit { it.copy(plate = v.uppercase().filter { ch -> ch.isLetterOrDigit() || ch == '-' || ch == ' ' }.take(14)) } }, "Number plate",
                    problem = p.plate ?: p.identity, placeholder = "LEB-4817", style = PlateStyle.copy(fontSize = 22.sp),
                    keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                )
                AnimatedVisibility(t.plate.isNotBlank()) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        NumberPlate(t.plate, size = 22.sp)
                        Text("The plate may be false", Modifier.weight(1f).padding(horizontal = 14.dp), style = Field.type.bodyMedium, color = Field.colors.ink)
                        Switch(!t.plateReliable, { v -> model.edit { it.copy(plateReliable = !v) } })
                    }
                }
                Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp)) {
                    FieldInput(t.make, { v -> model.edit { it.copy(make = v.take(30)) } }, "Make", Modifier.weight(1f), placeholder = "Toyota", keyboard = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Next))
                    FieldInput(t.model, { v -> model.edit { it.copy(model = v.take(30)) } }, "Model", Modifier.weight(1f), placeholder = "Corolla", keyboard = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done))
                }
                SectionTitle("Body")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BodyType.entries.forEach { b -> Choice(b.label, t.body == b, { model.edit { it.copy(body = b) } }) }
                }
                SectionTitle("Colour", trailing = t.color.label)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    VehicleColor.entries.forEach { v -> Swatch(v, t.color == v) { model.edit { it.copy(color = v) } } }
                }
                SectionTitle("Priority")
                Row(Modifier, Arrangement.spacedBy(8.dp)) { Priority.entries.forEach { v -> Choice(v.label, t.priority == v, { model.edit { it.copy(priority = v) } }, Modifier.weight(1f)) } }
                Spacer(Modifier.height(18.dp))
                FieldInput(t.marks, { v -> model.edit { it.copy(marks = v.take(300)) } }, "Distinguishing marks", placeholder = "Dents, stickers, roof bars", singleLine = false, keyboard = KeyboardOptions(KeyboardCapitalization.Sentences))
                Spacer(Modifier.height(20.dp))
            }
        }
        FieldButton(if (editing == null) "Start searching" else "Save changes", model::save, Modifier.navigationBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp).fillMaxWidth(), height = 56.dp)
    }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false }, containerColor = Field.colors.surface, titleContentColor = Field.colors.ink, textContentColor = Field.colors.muted,
            title = { Text("Discard your changes?") }, text = { Text("What you entered here has not been saved.") },
            confirmButton = { TextAction("Discard", { leaving = false; onBack() }, color = Field.colors.reject) }, dismissButton = { TextAction("Keep editing", { leaving = false }) },
        )
    }
}

@Composable
private fun Swatch(v: VehicleColor, chosen: Boolean, onClick: () -> Unit) {
    val ring = if (chosen) Field.colors.accent else Field.colors.line
    val fill = Color(v.argb)
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.RadioButton, onClick = onClick).border(if (chosen) 2.5.dp else 1.dp, ring, CircleShape).padding(5.dp).clip(CircleShape).background(fill)
            .semantics { contentDescription = v.label; selected = chosen },
        Alignment.Center,
    ) {
        val mark = if (v in setOf(VehicleColor.WHITE, VehicleColor.SILVER, VehicleColor.YELLOW)) Color(0xFF17191B) else Color.White
        if (v == VehicleColor.UNKNOWN) Text("?", style = Field.type.titleSmall, color = mark) else if (chosen) Icon(Glyphs.Check, null, Modifier.size(20.dp), tint = mark)
    }
}
