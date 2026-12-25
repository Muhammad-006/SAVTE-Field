package pk.savte.field.ui.settings

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import pk.savte.field.FieldApp
import pk.savte.field.domain.model.Connection
import pk.savte.field.domain.model.DataSource
import pk.savte.field.domain.model.SyncState
import pk.savte.field.platform.PhotoFiles
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.auth.CreatePinScreen
import pk.savte.field.ui.components.Choice
import pk.savte.field.ui.components.Fact
import pk.savte.field.ui.components.FieldButton
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.components.LiveDot
import pk.savte.field.ui.components.Panel
import pk.savte.field.ui.components.SectionTitle
import pk.savte.field.ui.components.TextAction
import pk.savte.field.ui.components.TopBar
import pk.savte.field.ui.theme.Field
import pk.savte.field.ui.theme.ThemeChoice

@Composable
fun SettingsScreen(onBack: () -> Unit, onSignIn: () -> Unit) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val session by c.session.session.collectAsStateWithLifecycle()
    val source by c.sync.source.collectAsStateWithLifecycle(DataSource.UNKNOWN)
    val connection by c.sync.connection.collectAsStateWithLifecycle()
    val pending by c.sync.pending().collectAsStateWithLifecycle(emptyList())
    var changingPin by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<String?>(null) }

    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        c.settings.update { it.copy(notify = ok) }
        if (!ok) refused = "Notifications are turned off for this app in the phone's settings."
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val ok = c.location.allowed()
        c.settings.update { s -> s.copy(attachLocation = ok) }
        if (!ok) refused = "Precise location is not allowed for this app in the phone's settings."
    }

    if (changingPin) {
        BackHandler { changingPin = false }
        CreatePinScreen(onDone = { changingPin = false }, onCancel = { changingPin = false })
        return
    }
    Column(Modifier.fillMaxSize().background(Field.colors.road).statusBarsPadding()) {
        TopBar("Settings", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 640.dp)) {
                val user = session?.user
                Panel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(52.dp).clip(CircleShape).background(Field.colors.raised), Alignment.Center) { Text(user?.initials.orEmpty(), style = Field.type.titleLarge) }
                            Column(Modifier.padding(start = 14.dp)) {
                                Text(user?.displayName.orEmpty(), style = Field.type.titleLarge)
                                Text("${if (user?.isOperator == true) "Operator" else "Officer"} ${user?.badge.orEmpty()}, ${user?.unit.orEmpty()}", style = Field.type.bodyMedium, color = Field.colors.muted)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LiveDot(connection)
                            Fact(
                                if (session?.demo == true) "Demo, no gateway" else session?.server.orEmpty() + if (source == DataSource.SIMULATED) ", simulated traffic" else "",
                                when (connection) {
                                    Connection.Live -> "Live"
                                    Connection.Connecting -> "Connecting"
                                    Connection.SignedOut -> "Session ended"
                                    else -> "Offline"
                                },
                                Modifier.weight(1f).padding(start = 8.dp),
                            )
                            if (connection == Connection.SignedOut) TextAction("Sign in", onSignIn) else if (connection is Connection.Offline) TextAction("Try now", c.sync::retryNow)
                        }
                    }
                }

                SectionTitle("Appearance")
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    ThemeChoice.entries.forEach { t ->
                        Choice(t.label, settings.theme == t.name, { c.settings.update { it.copy(theme = t.name) } }, Modifier.weight(1f)) {
                            Icon(when (t) { ThemeChoice.SYSTEM -> Glyphs.Phone; ThemeChoice.LIGHT -> Glyphs.Sun; ThemeChoice.DARK -> Glyphs.Moon }, null, Modifier.size(16.dp), tint = Field.colors.muted)
                        }
                    }
                }

                SectionTitle("Alerts")
                Panel(Modifier.fillMaxWidth()) {
                    Column {
                        Toggle(Glyphs.Alerts, "Notify me about new sightings", "Only while the app is in the background", settings.notify) { on ->
                            if (on && Build.VERSION.SDK_INT >= 33) askNotify.launch("android.permission.POST_NOTIFICATIONS") else c.settings.update { it.copy(notify = on) }
                        }
                        Toggle(Glyphs.Radio, "Keep listening in the background", "Uses more battery. A closed network has no push service to wake the app.", settings.background) { on -> c.settings.update { it.copy(background = on) } }
                        Toggle(Glyphs.Pin, "Attach my location to decisions", "Your last known position, sent with the decision and nothing else", settings.attachLocation) { on ->
                            if (on && !c.location.allowed()) askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) else c.settings.update { it.copy(attachLocation = on) }
                        }
                    }
                }

                SectionTitle("Security")
                Text("Lock the app after leaving it for", style = Field.type.bodyMedium, color = Field.colors.ink)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "At once", 1 to "1 min", 5 to "5 min", 15 to "15 min").forEach { (m, label) ->
                        Choice(label, settings.lockAfterMinutes == m, { c.settings.update { it.copy(lockAfterMinutes = m) } }, Modifier.weight(1f))
                    }
                }
                Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
                    FieldButton("Change PIN", { changingPin = true }, Modifier.weight(1f), quiet = true, height = 48.dp)
                    FieldButton("Lock now", c.pin::lockNow, Modifier.weight(1f), Glyphs.Lock, quiet = true, height = 48.dp)
                }

                Spacer(Modifier.height(28.dp))
                FieldButton(if (session?.demo == true) "Leave the demo" else "Sign out", { leaving = true }, Modifier.fillMaxWidth(), Glyphs.SignOut, quiet = true)
                Text(
                    "SAVTE Field 1.0. Demo and simulated vehicles, plates and sightings are invented.", Modifier.navigationBarsPadding().padding(vertical = 20.dp), style = Field.type.bodySmall, color = Field.colors.muted,
                )
            }
        }
    }
    refused?.let { why ->
        AlertDialog(
            onDismissRequest = { refused = null }, containerColor = Field.colors.surface, titleContentColor = Field.colors.ink, textContentColor = Field.colors.muted,
            title = { Text("Permission needed") }, text = { Text(why) },
            confirmButton = {
                TextAction("Open phone settings", {
                    refused = null
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                })
            },
            dismissButton = { TextAction("Not now", { refused = null }) },
        )
    }
    if (leaving) {
        val unsent = pending.count { it.state == SyncState.WAITING }
        AlertDialog(
            onDismissRequest = { leaving = false }, containerColor = Field.colors.surface, titleContentColor = Field.colors.ink, textContentColor = Field.colors.muted,
            title = { Text(if (session?.demo == true) "Leave the demo?" else "Sign out?") },
            text = {
                Text(
                    if (unsent > 0) "$unsent ${if (unsent == 1) "change has" else "changes have"} not been sent and will be lost. Everything saved on this phone is erased."
                    else "Everything saved on this phone is erased, including the PIN.",
                )
            },
            confirmButton = {
                TextAction(if (session?.demo == true) "Leave" else "Sign out", {
                    leaving = false
                    val app = context.applicationContext as FieldApp
                    c.scope.launch {
                        c.session.signOut()
                        c.pin.forget()
                        PhotoFiles.clear(app)
                        app.notifier.clearAll()
                    }
                }, color = Field.colors.reject)
            },
            dismissButton = { TextAction("Stay", { leaving = false }) },
        )
    }
}

@Composable
private fun Toggle(icon: ImageVector, title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!on) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = Field.colors.muted)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = Field.type.titleSmall)
            Text(detail, style = Field.type.bodySmall, color = Field.colors.muted)
        }
        Switch(on, onChange)
    }
}
