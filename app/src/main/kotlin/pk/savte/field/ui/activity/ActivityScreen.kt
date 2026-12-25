package pk.savte.field.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pk.savte.field.domain.model.AuditEntry
import pk.savte.field.domain.model.PendingChange
import pk.savte.field.domain.model.SyncState
import pk.savte.field.domain.repo.AuditRepository
import pk.savte.field.domain.repo.SyncRepository
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.components.EmptyState
import pk.savte.field.ui.components.GlyphButton
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.components.Panel
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.steady
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date

class ActivityViewModel(audit: AuditRepository, private val sync: SyncRepository) : ViewModel() {
    data class State(val loading: Boolean = true, val pending: List<PendingChange> = emptyList(), val days: Map<LocalDate, List<AuditEntry>> = emptyMap())

    val state = combine(audit.entries(), sync.pending()) { entries, pending ->
        State(false, pending, entries.groupBy { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate() })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), State())

    fun dismiss(id: Long) {
        viewModelScope.launch { sync.discard(id) }
    }
}

@Composable
fun ActivityScreen(onSighting: (String) -> Unit, onTarget: (String) -> Unit) {
    val c = LocalContainer.current
    val model = viewModel { ActivityViewModel(c.audit, c.sync) }
    val s by model.state.collectAsStateWithLifecycle()
    val clock = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp)) {
        item(key = "title") {
            Text("Activity", Modifier.padding(start = 4.dp, top = 14.dp).semantics { heading() }, style = Field.type.displaySmall, color = Field.colors.ink)
            Text("Who decided what, and when. The gateway keeps this record and does not allow edits.", Modifier.padding(start = 4.dp, bottom = 12.dp), style = Field.type.bodyMedium, color = Field.colors.muted)
        }
        if (s.pending.isNotEmpty()) {
            item(key = "pending") {
                Panel(Modifier.fillMaxWidth().padding(bottom = 8.dp).animateItem()) {
                    Column(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp)) {
                        Text("On this phone only", style = Field.type.titleSmall, color = Field.colors.ink)
                        s.pending.forEach { PendingRow(it) { model.dismiss(it.id) } }
                    }
                }
            }
        }
        if (!s.loading && s.days.isEmpty()) item(key = "empty") { EmptyState(Glyphs.History, "Nothing recorded yet", "Decisions and changes to targets appear here.") }
        s.days.forEach { (day, entries) ->
            item(key = day.toString()) { Text(dayName(day), Modifier.padding(start = 4.dp, top = 18.dp, bottom = 6.dp).semantics { heading() }, style = Field.type.titleSmall, color = Field.colors.muted) }
            items(entries, key = { it.seq }) { e ->
                val open: (() -> Unit)? = when (e.entity) {
                    "sighting" -> ({ onSighting(e.entityId) })
                    "target" -> ({ onTarget(e.entityId) })
                    else -> null
                }
                EntryRow(e, clock.format(Date(e.at)), open, Modifier.animateItem())
            }
        }
    }
}

private fun dayName(day: LocalDate): String = when (day) {
    LocalDate.now() -> "Today"
    LocalDate.now().minusDays(1) -> "Yesterday"
    else -> day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
}

@Composable
private fun PendingRow(p: PendingChange, onDismiss: () -> Unit) {
    val waiting = p.state == SyncState.WAITING
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (waiting) Glyphs.Sync else Glyphs.Warning, null, Modifier.size(18.dp), tint = if (waiting) Field.colors.muted else Field.colors.reject)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(p.title, style = Field.type.bodyMedium, color = Field.colors.ink)
            Text(
                when {
                    !waiting -> p.problem ?: "The gateway did not accept this."
                    p.attempts > 0 -> "Not sent yet. Trying again."
                    else -> "Waiting to be sent"
                },
                style = Field.type.bodySmall, color = Field.colors.muted,
            )
        }
        GlyphButton(if (waiting) Glyphs.Trash else Glyphs.Check, if (waiting) "Discard this change" else "Got it", onDismiss, tint = Field.colors.muted)
    }
}

@Composable
private fun look(action: String): Triple<ImageVector, Color, String> = when (action) {
    "SIGHTING_CONFIRMED" -> Triple(Glyphs.Check, Field.colors.confirm, "confirmed a sighting")
    "SIGHTING_AUTO" -> Triple(Glyphs.Check, Field.colors.confirm, "confirmed a sighting automatically")
    "SIGHTING_REJECTED" -> Triple(Glyphs.Close, Field.colors.reject, "rejected a sighting")
    "SIGHTING_FLAGGED" -> Triple(Glyphs.Flag, Field.colors.flag, "flagged a sighting")
    "TARGET_ADDED" -> Triple(Glyphs.Plus, Field.colors.accent, "added a target")
    "TARGET_EDITED" -> Triple(Glyphs.Edit, Field.colors.accent, "edited a target")
    "PHOTO_ADDED" -> Triple(Glyphs.Camera, Field.colors.accent, "added a photo")
    "TARGET_ACTIVE" -> Triple(Glyphs.Play, Field.colors.accent, "restarted a search")
    "TARGET_PAUSED" -> Triple(Glyphs.Pause, Field.colors.muted, "paused a search")
    "TARGET_CLOSED" -> Triple(Glyphs.Lock, Field.colors.muted, "closed a target")
    "SIGNED_IN" -> Triple(Glyphs.Phone, Field.colors.muted, "signed in")
    else -> Triple(Glyphs.History, Field.colors.muted, action.lowercase().replace('_', ' '))
}

@Composable
private fun EntryRow(e: AuditEntry, time: String, onOpen: (() -> Unit)?, modifier: Modifier) {
    val (icon, color, words) = look(e.action)
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).padding(horizontal = 4.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(color.copy(alpha = 0.15f)), Alignment.Center) { Icon(icon, null, Modifier.size(17.dp), tint = color) }
        Column(Modifier.weight(1f)) {
            Text("${e.actor} $words", style = Field.type.bodyMedium, color = Field.colors.ink)
            if (e.detail.isNotBlank()) Text(e.detail, style = Field.type.bodySmall, color = Field.colors.muted)
        }
        Text(time, style = Field.type.bodySmall.steady(), color = Field.colors.muted)
    }
}
