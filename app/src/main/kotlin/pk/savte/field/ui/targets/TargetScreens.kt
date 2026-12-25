package pk.savte.field.ui.targets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.SubcomposeAsyncImage
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pk.savte.field.di.AppContainer
import pk.savte.field.domain.logic.Permissions
import pk.savte.field.domain.logic.ago
import pk.savte.field.domain.model.FeedItem
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.Priority
import pk.savte.field.domain.model.Sighting
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.TargetStatus
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.components.EmptyState
import pk.savte.field.ui.components.Fact
import pk.savte.field.ui.components.FieldButton
import pk.savte.field.ui.components.GlyphButton
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.components.LocalImageAddress
import pk.savte.field.ui.components.NumberPlate
import pk.savte.field.ui.components.Panel
import pk.savte.field.ui.components.SectionTitle
import pk.savte.field.ui.components.Shimmer
import pk.savte.field.ui.components.Tag
import pk.savte.field.ui.components.TextAction
import pk.savte.field.ui.components.TopBar
import pk.savte.field.ui.components.VehicleArt
import pk.savte.field.ui.components.rememberNow
import pk.savte.field.ui.feed.SightingCard
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.travels

class TargetsViewModel(c: AppContainer) : ViewModel() {
    data class State(val loading: Boolean = true, val targets: List<Target> = emptyList(), val map: MapPack? = null)

    val state = combine(c.targets.targets(), c.map.map()) { t, m -> State(m == null, t, m) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), State())
}

@Composable
fun TargetsScreen(onOpen: (String) -> Unit, onAdd: () -> Unit) {
    val c = LocalContainer.current
    val model = viewModel { TargetsViewModel(c) }
    val s by model.state.collectAsStateWithLifecycle()
    val now by rememberNow()
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 100.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "title") {
                Text("Targets", Modifier.padding(start = 4.dp, top = 14.dp, bottom = 8.dp).semantics { heading() }, style = Field.type.displaySmall, color = Field.colors.ink)
            }
            when {
                s.loading -> items(3) { Shimmer(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(16.dp))) }
                s.targets.isEmpty() -> item(key = "empty") { EmptyState(Glyphs.Car, "No targets yet", "Add a vehicle and every camera starts looking for it.") }
                else -> items(s.targets, key = { it.id }) { TargetCard(it, s.map, now, Modifier.animateItem()) { onOpen(it.id) } }
            }
        }
        FieldButton("Add target", onAdd, Modifier.align(Alignment.BottomEnd).padding(18.dp), Glyphs.Plus, height = 56.dp)
    }
}

@Composable
private fun TargetCard(t: Target, map: MapPack?, now: Long, modifier: Modifier, onClick: () -> Unit) {
    val quiet = t.status != TargetStatus.ACTIVE
    Panel(modifier.fillMaxWidth(), onClick) {
        Row(Modifier.padding(12.dp).alpha(if (quiet) 0.62f else 1f), verticalAlignment = Alignment.CenterVertically) {
            TargetPicture(t, Modifier.travels("target-${t.id}").size(104.dp, 84.dp).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.weight(1f).padding(start = 14.dp), Arrangement.spacedBy(5.dp)) {
                Text(t.label, style = Field.type.titleSmall, color = Field.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (t.plate.isNotBlank()) NumberPlate(t.plate, size = 15.sp) else Text("Plate unknown", style = Field.type.bodySmall, color = Field.colors.muted)
                    if (quiet) Tag(t.status.label, Field.colors.muted) else if (t.priority == Priority.HIGH) Tag("High priority", Field.colors.reject)
                }
                Text(lastSeen(t, map, now), style = Field.type.bodySmall, color = Field.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (t.unsynced) Icon(Glyphs.Sync, "Waiting to be sent", Modifier.size(16.dp), tint = Field.colors.muted)
        }
    }
}

private fun lastSeen(t: Target, map: MapPack?, now: Long): String {
    val at = t.lastSeenAt ?: return "Not confirmed anywhere yet"
    return "Confirmed at ${map?.cameraName(t.lastCameraId) ?: t.lastCameraId}, ${ago(now - at)}"
}

/** The target's photo, or a drawing of the vehicle described. */
@Composable
fun TargetPicture(t: Target, modifier: Modifier = Modifier) {
    Box(modifier.background(Field.colors.raised), Alignment.Center) {
        val drawing: @Composable () -> Unit = { VehicleArt(t.body, t.color, Modifier.fillMaxSize().padding(12.dp)) }
        val photo = t.photo
        if (photo == null) {
            drawing()
        } else {
            SubcomposeAsyncImage(
                model = LocalImageAddress.current(photo), contentDescription = "Photo of ${t.label}", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                loading = { Shimmer(Modifier.fillMaxSize()) }, error = { drawing() },
            )
        }
    }
}

class TargetViewModel(private val id: String, private val c: AppContainer) : ViewModel() {
    data class State(val loading: Boolean = true, val target: Target? = null, val sightings: List<Sighting> = emptyList(), val map: MapPack? = null)

    val state = combine(c.targets.target(id), c.sightings.forTarget(id), c.map.map()) { t, s, m -> State(false, t, s, m) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), State())

    fun setStatus(status: TargetStatus) {
        viewModelScope.launch { c.targets.setStatus(id, status) }
    }
}

@Composable
fun TargetScreen(id: String, onBack: () -> Unit, onSighting: (String) -> Unit, onEdit: (String) -> Unit, onMap: (String) -> Unit) {
    val c = LocalContainer.current
    val model = viewModel(key = id) { TargetViewModel(id, c) }
    val s by model.state.collectAsStateWithLifecycle()
    val session by c.session.session.collectAsStateWithLifecycle()
    val now by rememberNow()
    var closing by remember { mutableStateOf(false) }
    val t = s.target
    Column(Modifier.fillMaxSize().background(Field.colors.road).statusBarsPadding()) {
        TopBar(t?.label.orEmpty(), onBack) {
            if (t != null && session?.user?.let { Permissions.canEdit(it, t) } == true) GlyphButton(Glyphs.Edit, "Edit target", { onEdit(id) })
        }
        if (t == null) {
            if (!s.loading) EmptyState(Glyphs.Car, "This target is not on the phone", "It may have been removed at the gateway.")
            return@Column
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "picture") { TargetPicture(t, Modifier.travels("target-$id").fillMaxWidth().aspectRatio(1.9f).clip(RoundedCornerShape(18.dp))) }
            item(key = "facts") {
                Column(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(8.dp)) {
                    Row(Modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        if (t.plate.isNotBlank()) NumberPlate(t.plate, size = 28.sp)
                        Tag(t.status.label, if (t.status == TargetStatus.ACTIVE) Field.colors.accent else Field.colors.muted)
                        if (t.priority == Priority.HIGH) Tag("High priority", Field.colors.reject)
                    }
                    if (t.plate.isNotBlank() && !t.plateReliable) Text("The plate may be false, so it does not count in the match.", style = Field.type.bodySmall, color = Field.colors.muted)
                    Fact("Vehicle", listOf(t.vehicle, t.body.label.lowercase()).distinct().joinToString(", "))
                    if (t.marks.isNotBlank()) Fact("Marks", t.marks)
                    Text(lastSeen(t, s.map, now), style = Field.type.bodyMedium, color = Field.colors.muted)
                    if (t.unsynced) Text("Changes are waiting to be sent.", style = Field.type.bodySmall, color = Field.colors.muted)
                }
            }
            item(key = "actions") {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(10.dp)) {
                    FieldButton("Show on map", { onMap(id) }, Modifier.weight(1f), Glyphs.Map, enabled = t.status == TargetStatus.ACTIVE)
                    if (session?.user?.let(Permissions::canChangeStatus) == true) {
                        when (t.status) {
                            TargetStatus.ACTIVE -> FieldButton("Pause", { model.setStatus(TargetStatus.PAUSED) }, Modifier.weight(1f), Glyphs.Pause, quiet = true)
                            else -> FieldButton("Search again", { model.setStatus(TargetStatus.ACTIVE) }, Modifier.weight(1f), Glyphs.Play, quiet = true)
                        }
                    }
                }
                if (session?.user?.let(Permissions::canChangeStatus) == true && t.status != TargetStatus.CLOSED) {
                    TextAction("Close this target", { closing = true }, color = Field.colors.reject)
                }
            }
            val route = s.sightings.filter { it.status == SightingStatus.CONFIRMED }.sortedBy { it.seenAt }.takeLast(8)
            if (route.isNotEmpty()) {
                item(key = "route") {
                    SectionTitle("Confirmed route", Modifier.padding(horizontal = 4.dp))
                    Route(route, s.map, now)
                }
            }
            item(key = "all") { SectionTitle("Sightings", Modifier.padding(horizontal = 4.dp), trailing = s.sightings.size.toString()) }
            if (s.sightings.isEmpty()) item(key = "none") { Text("No camera has reported this vehicle yet.", Modifier.padding(horizontal = 4.dp), style = Field.type.bodyMedium, color = Field.colors.muted) }
            items(s.sightings.take(30), key = { it.id }) { x -> SightingCard(FeedItem(x, t, s.map?.cameraName(x.cameraId) ?: x.cameraId), now, Modifier.animateItem(), showTarget = false) { onSighting(x.id) } }
        }
    }
    if (closing) {
        AlertDialog(
            onDismissRequest = { closing = false }, containerColor = Field.colors.surface, titleContentColor = Field.colors.ink, textContentColor = Field.colors.muted,
            title = { Text("Close this target?") }, text = { Text("The cameras stop looking for it. Its sightings stay in the record, and you can start the search again later.") },
            confirmButton = {
                TextAction("Close target", {
                    closing = false
                    model.setStatus(TargetStatus.CLOSED)
                }, color = Field.colors.reject)
            },
            dismissButton = { TextAction("Keep searching", { closing = false }) },
        )
    }
}

/** Confirmed stops in order, joined by a road. */
@Composable
private fun Route(stops: List<Sighting>, map: MapPack?, now: Long) {
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            stops.forEachIndexed { i, s ->
                val last = i == stops.lastIndex
                Row(Modifier.height(if (last) 24.dp else 44.dp)) {
                    Column(Modifier.width(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.padding(top = 5.dp).size(12.dp).clip(CircleShape).background(if (last) Field.colors.confirm else Field.colors.line))
                        if (!last) Box(Modifier.width(2.dp).weight(1f).background(Field.colors.line))
                    }
                    Text(map?.cameraName(s.cameraId) ?: s.cameraId, Modifier.weight(1f).padding(start = 12.dp), style = if (last) Field.type.titleSmall else Field.type.bodyMedium, color = Field.colors.ink)
                    Text(ago(now - s.seenAt), style = Field.type.bodySmall, color = Field.colors.muted)
                }
            }
        }
    }
}
