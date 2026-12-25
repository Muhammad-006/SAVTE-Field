package pk.savte.field.ui.feed

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pk.savte.field.domain.logic.ago
import pk.savte.field.domain.logic.percent
import pk.savte.field.domain.model.ArrivalWindow
import pk.savte.field.domain.model.Connection
import pk.savte.field.domain.model.DataSource
import pk.savte.field.domain.model.FeedItem
import pk.savte.field.domain.model.MapPack
import pk.savte.field.domain.model.PendingChange
import pk.savte.field.domain.model.SightingStatus
import pk.savte.field.domain.model.SyncState
import pk.savte.field.domain.model.Target
import pk.savte.field.domain.repo.MapRepository
import pk.savte.field.domain.repo.SightingRepository
import pk.savte.field.domain.repo.SyncRepository
import pk.savte.field.domain.repo.TargetRepository
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.components.ArrivalTrack
import pk.savte.field.ui.components.Choice
import pk.savte.field.ui.components.ConnectionStrip
import pk.savte.field.ui.components.EmptyState
import pk.savte.field.ui.components.EvidenceImage
import pk.savte.field.ui.components.FieldButton
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.components.LiveDot
import pk.savte.field.ui.components.NumberPlate
import pk.savte.field.ui.components.Panel
import pk.savte.field.ui.components.Shimmer
import pk.savte.field.ui.components.SourceStrip
import pk.savte.field.ui.components.Tag
import pk.savte.field.ui.components.WindowCountdown
import pk.savte.field.ui.components.rememberNow
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.steady
import pk.savte.field.ui.travels

enum class FeedFilter(val label: String) { TO_DECIDE("To decide"), FLAGGED("Flagged"), ALL("All") }

class FeedViewModel(sightings: SightingRepository, map: MapRepository, targets: TargetRepository, sync: SyncRepository) : ViewModel() {
    data class State(
        val loading: Boolean = true,
        val items: List<FeedItem> = emptyList(),
        val counts: Map<FeedFilter, Int> = emptyMap(),
        val windows: List<ArrivalWindow> = emptyList(),
        val targets: Map<String, Target> = emptyMap(),
        val map: MapPack? = null,
        val pending: List<PendingChange> = emptyList(),
    )

    val filter = MutableStateFlow(FeedFilter.TO_DECIDE)
    private val scene = combine(map.map(), map.windows(), targets.targets(), sync.pending()) { m, w, t, p -> State(false, windows = w, targets = t.associateBy { it.id }, map = m, pending = p) }

    val state = combine(sightings.feed(), filter, scene) { all, f, s ->
        val groups = mapOf(
            FeedFilter.TO_DECIDE to all.filter { it.sighting.status == SightingStatus.PENDING },
            FeedFilter.FLAGGED to all.filter { it.sighting.status == SightingStatus.FLAGGED },
            FeedFilter.ALL to all,
        )
        s.copy(loading = s.map == null, items = groups.getValue(f), counts = groups.mapValues { it.value.size })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), State())
}

@Composable
fun FeedScreen(onOpen: (String) -> Unit, onMap: (String) -> Unit, onSettings: () -> Unit, onSignIn: () -> Unit) {
    val c = LocalContainer.current
    val model = viewModel { FeedViewModel(c.sightings, c.map, c.targets, c.sync) }
    val s by model.state.collectAsStateWithLifecycle()
    val filter by model.filter.collectAsStateWithLifecycle()
    val source by c.sync.source.collectAsStateWithLifecycle(DataSource.UNKNOWN)
    val connection by c.sync.connection.collectAsStateWithLifecycle()
    val session by c.session.session.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val now by rememberNow()
    val next = s.windows.firstOrNull { it.endAt > now }

    // Reading further down must not be interrupted: new alerts are announced, not scrolled to.
    val away by remember { derivedStateOf { list.firstVisibleItemIndex > 1 } }
    val newest = s.items.firstOrNull()?.sighting?.id
    var seen by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(newest, away, filter) { if (!away) seen = newest }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Alerts", Modifier.semantics { heading() }, style = Field.type.displaySmall, color = Field.colors.ink)
                    Spacer(Modifier.width(10.dp))
                    LiveDot(connection)
                    Text(
                        when (connection) {
                            Connection.Live -> if (session?.demo == true) "Demo" else "Live"
                            Connection.Connecting -> "Connecting"
                            else -> "Saved data"
                        },
                        Modifier.padding(start = 4.dp), style = Field.type.labelMedium, color = Field.colors.muted,
                    )
                }
            }
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(Field.colors.raised).clickable(role = Role.Button, onClick = onSettings).semantics { contentDescription = "Settings and account" },
                Alignment.Center,
            ) { Text(session?.user?.initials.orEmpty(), style = Field.type.labelLarge, color = Field.colors.ink) }
        }
        SourceStrip(source, session?.server.orEmpty(), onConnect = onSignIn)
        ConnectionStrip(connection, s.pending.count { it.state == SyncState.WAITING }, c.sync::retryNow, onSignIn)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
            FeedFilter.entries.forEach { f -> Choice(f.label + (s.counts[f]?.takeIf { it > 0 && f != FeedFilter.ALL }?.let { "  $it" } ?: ""), filter == f, { model.filter.value = f }) }
        }
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize().widthIn(max = 720.dp), list, PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (next != null) {
                    item(key = "next") { NextArrival(next, s.targets[next.targetId], s.map, Modifier.animateItem()) { onMap(next.targetId) } }
                }
                when {
                    s.loading -> items(3) { Shimmer(Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(16.dp))) }
                    s.items.isEmpty() -> item(key = "empty") {
                        when (filter) {
                            FeedFilter.TO_DECIDE -> EmptyState(Glyphs.Check, "Nothing to decide", "New sightings appear here as soon as a camera reports one.")
                            FeedFilter.FLAGGED -> EmptyState(Glyphs.Flag, "Nothing flagged", "Flag a sighting when you want someone else to look at it.")
                            FeedFilter.ALL -> EmptyState(Glyphs.Cctv, "No sightings yet", "The cameras are searching. Reports will appear here.")
                        }
                    }
                    else -> items(s.items, key = { it.sighting.id }) { SightingCard(it, now, Modifier.animateItem()) { onOpen(it.sighting.id) } }
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                away && newest != null && newest != seen, Modifier.align(Alignment.TopCenter).padding(top = 8.dp), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically(),
            ) { FieldButton("New sighting", { scope.launch { list.animateScrollToItem(0) } }, icon = Glyphs.Radio, height = 44.dp) }
        }
    }
}

/** The single most useful fact on this screen: where to look next, and for how long. */
@Composable
private fun NextArrival(w: ArrivalWindow, target: Target?, map: MapPack?, modifier: Modifier, onClick: () -> Unit) {
    Panel(modifier.fillMaxWidth(), onClick) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Watch ${map?.cameraName(w.toCameraId).orEmpty()}", style = Field.type.titleMedium, color = Field.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${target?.label ?: "Target"}, last at ${map?.cameraName(w.fromCameraId).orEmpty()}", style = Field.type.bodySmall, color = Field.colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                WindowCountdown(w)
            }
            ArrivalTrack(w, Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
fun SightingCard(item: FeedItem, now: Long, modifier: Modifier = Modifier, showTarget: Boolean = true, onClick: () -> Unit) {
    val s = item.sighting
    val pending = s.status == SightingStatus.PENDING
    val edge by animateColorAsState(if (pending) Field.colors.accent else Field.colors.of(s.status).copy(alpha = 0.5f), label = "edge")
    Panel(modifier.fillMaxWidth(), onClick) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                EvidenceImage(
                    s.evidence.lastOrNull()?.url, s.body, s.color, "", true,
                    Modifier.travels("evidence-${s.id}").size(width = 108.dp, height = 96.dp).clip(RoundedCornerShape(10.dp)),
                )
                Box(Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(5.dp)).background(Field.colors.road.copy(alpha = 0.88f)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                    Text(percent(s.confidence), style = Field.type.labelMedium.steady(), color = Field.colors.ink)
                }
            }
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp), Arrangement.spacedBy(5.dp)) {
                Text(if (showTarget) item.target?.label ?: "Unknown target" else item.cameraName, style = Field.type.titleSmall, color = Field.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (showTarget) "${item.cameraName}, ${ago(now - s.seenAt)}" else ago(now - s.seenAt), style = Field.type.bodySmall, color = Field.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    NumberPlate(s.plateGuess, expected = item.target?.plate, size = 15.sp)
                    when {
                        !pending -> Tag(s.statusLabel, Field.colors.of(s.status))
                        s.withinWindow -> Tag("On time", Field.colors.time, icon = Glyphs.Clock)
                    }
                }
            }
            if (s.unsynced) Icon(Glyphs.Sync, "Waiting to be sent", Modifier.size(16.dp), tint = Field.colors.muted) else Icon(Glyphs.Next, null, Modifier.size(18.dp), tint = edge)
        }
    }
}
