package pk.savte.field.ui.map

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import pk.savte.field.domain.logic.ago
import pk.savte.field.domain.logic.MapMarkers
import pk.savte.field.domain.model.ArrivalWindow
import pk.savte.field.domain.model.FeedItem
import pk.savte.field.domain.model.GeoPoint
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.model.TargetStatus
import pk.savte.field.domain.repo.MapRepository
import pk.savte.field.domain.repo.SightingRepository
import pk.savte.field.domain.repo.TargetRepository
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.components.ArrivalTrack
import pk.savte.field.ui.components.Choice
import pk.savte.field.ui.components.GlyphButton
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.components.Panel
import pk.savte.field.ui.components.Shimmer
import pk.savte.field.ui.components.StatusTag
import pk.savte.field.ui.components.TextAction
import pk.savte.field.ui.components.VehicleArt
import pk.savte.field.ui.components.WindowCountdown
import pk.savte.field.ui.components.rememberNow
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.Motion

class MapViewModel(map: MapRepository, targets: TargetRepository, sightings: SightingRepository) : ViewModel() {
    data class State(val map: MapPack? = null, val windows: List<ArrivalWindow> = emptyList(), val targets: List<Target> = emptyList(), val feed: List<FeedItem> = emptyList())

    val state = combine(map.map(), map.windows(), targets.targets(), sightings.feed()) { m, w, t, f -> State(m, w, t, f) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), State())
}

@Composable
fun MapScreen(initialTarget: String?, onSighting: (String) -> Unit, onTarget: (String) -> Unit) {
    val c = LocalContainer.current
    val model = viewModel { MapViewModel(c.map, c.targets, c.sightings) }
    val s by model.state.collectAsStateWithLifecycle()
    var onlyTarget by rememberSaveable { mutableStateOf(initialTarget) }
    var cameraId by rememberSaveable { mutableStateOf<String?>(null) }
    val now by rememberNow()
    val view = remember { MapViewport() }
    // Opening the map from a card picks that card's car once. Coming back later keeps whatever was chosen since.
    var applied by rememberSaveable { mutableStateOf(initialTarget) }
    LaunchedEffect(initialTarget) {
        if (initialTarget != null && applied != initialTarget) onlyTarget = initialTarget
        applied = initialTarget
    }

    val map = s.map
    if (map == null) {
        Shimmer(Modifier.fillMaxSize())
        return
    }
    val active = s.targets.filter { it.status == TargetStatus.ACTIVE }
    val chosen = onlyTarget?.takeIf { id -> active.any { it.id == id } }
    val windows = s.windows.filter { it.endAt > now && (chosen == null || it.targetId == chosen) }
    val shown = active.filter { chosen == null || it.id == chosen }
    val markers = remember(shown, s.feed) { MapMarkers.of(shown, s.feed.map { it.sighting }) }
    val here: GeoPoint? = remember(now / 15_000) { c.location.last()?.takeIf { it in map.bounds } }

    LaunchedEffect(chosen, view.ready) {
        val points = windows.flatMap { w -> map.road(w.roadId)?.path.orEmpty() } + markers.mapNotNull { map.camera(it.cameraId)?.position }
        if (view.ready && chosen != null && points.isNotEmpty()) view.showAll(points) else if (view.ready && chosen == null) view.fit()
    }

    Box(Modifier.fillMaxSize().background(Field.colors.mapLand)) {
        DistrictMap(map, windows, markers, here, view, cameraId, { cameraId = it }, Modifier.fillMaxSize())

        Row(Modifier.statusBarsPadding().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
            val chip = Modifier.clip(RoundedCornerShape(10.dp)).background(Field.colors.surface)
            Choice("All targets", chosen == null, { onlyTarget = null }, chip)
            active.forEach { t -> Choice(t.label, chosen == t.id, { onlyTarget = if (chosen == t.id) null else t.id }, chip) { VehicleArt(t.body, t.color, Modifier.size(34.dp, 18.dp)) } }
        }
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 12.dp), Arrangement.spacedBy(10.dp)) {
            val round = Modifier.border(1.dp, Field.colors.line, CircleShape)
            GlyphButton(Glyphs.Plus, "Zoom in", { view.zoomBy(2f) }, round, fill = Field.colors.surface)
            GlyphButton(Glyphs.Locate, "Show the whole district", { view.fit() }, round, fill = Field.colors.surface)
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            if (map.credit.isNotEmpty()) {
                Text(
                    map.credit, Modifier.padding(start = 16.dp).clip(RoundedCornerShape(4.dp)).background(Field.colors.mapLand.copy(alpha = 0.75f)).padding(horizontal = 6.dp, vertical = 1.dp),
                    style = Field.type.labelSmall, color = Field.colors.muted,
                )
            }
            AnimatedVisibility(cameraId != null, enter = slideInVertically(Motion.settle()) { it } + fadeIn(), exit = slideOutVertically(Motion.exit()) { it } + fadeOut()) {
                AnimatedContent(cameraId, label = "camera") { id -> if (id != null) CameraCard(id, map, s.feed.firstOrNull { it.sighting.cameraId == id }, now, onSighting) { cameraId = null } }
            }
            AnimatedVisibility(cameraId == null && windows.isNotEmpty(), enter = slideInVertically(Motion.settle()) { it } + fadeIn(), exit = slideOutVertically(Motion.exit()) { it } + fadeOut()) {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(windows, key = { it.id }) { w ->
                        WindowCard(w, active.firstOrNull { it.id == w.targetId }, map, Modifier.animateItem()) {
                            view.showAll(map.road(w.roadId)?.path.orEmpty())
                        }
                    }
                }
            }
            if (cameraId == null && windows.isEmpty()) {
                Panel(Modifier.padding(16.dp).fillMaxWidth()) {
                    Text(
                        if (active.isEmpty()) "No targets are being searched for right now." else "No arrival windows are open. One opens after the next sighting.",
                        Modifier.padding(16.dp), style = Field.type.bodyMedium, color = Field.colors.muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun WindowCard(w: ArrivalWindow, target: Target?, map: MapPack, modifier: Modifier, onClick: () -> Unit) {
    Panel(modifier.width(292.dp), onClick) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(map.cameraName(w.toCameraId), style = Field.type.titleSmall, color = Field.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(target?.label ?: "Target", style = Field.type.bodySmall, color = Field.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                WindowCountdown(w)
            }
            ArrivalTrack(w, Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun CameraCard(id: String, map: MapPack, last: FeedItem?, now: Long, onSighting: (String) -> Unit, onClose: () -> Unit) {
    val camera = map.camera(id) ?: return
    Panel(Modifier.padding(16.dp).fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyphs.Cctv, null, Modifier.size(22.dp), tint = if (camera.online) Field.colors.accent else Field.colors.muted)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(camera.name, style = Field.type.titleMedium, color = Field.colors.ink)
                    Text("${camera.id}, ${map.branches(id).size} roads", style = Field.type.bodySmall, color = Field.colors.muted)
                }
                GlyphButton(Glyphs.Close, "Close", onClose)
            }
            if (last == null) {
                Text("No sightings here yet.", Modifier.padding(top = 4.dp), style = Field.type.bodyMedium, color = Field.colors.muted)
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${last.target?.label ?: "Target"}, ${ago(now - last.sighting.seenAt)}", style = Field.type.bodyMedium, color = Field.colors.ink)
                        if (last.sighting.status != SightingStatus.PENDING) StatusTag(last.sighting, Modifier.padding(top = 6.dp))
                    }
                    TextAction("Open sighting", { onSighting(last.sighting.id) }, Modifier.padding(end = 6.dp))
                }
            }
        }
    }
}
