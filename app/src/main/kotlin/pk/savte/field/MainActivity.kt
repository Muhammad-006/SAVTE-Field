package pk.savte.field

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import pk.savte.field.ui.FieldRoot
import pk.savte.field.ui.LocalContainer
import pk.savte.field.ui.components.LocalClock
import pk.savte.field.ui.components.LocalImageAddress
import pk.savte.field.ui.theme.FieldTheme
import pk.savte.field.ui.theme.ThemeChoice

class MainActivity : ComponentActivity() {
    /** A sighting opened from a notification. It waits here until the PIN has been entered. */
    private val requested = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) requested.value = intent.getStringExtra(SIGHTING)
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            FieldTheme(ThemeChoice.entries.firstOrNull { it.name == settings.theme } ?: ThemeChoice.SYSTEM) {
                CompositionLocalProvider(LocalContainer provides container, LocalClock provides container.clock, LocalImageAddress provides container::imageAddress) {
                    FieldRoot(requested) { requested.value = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(SIGHTING)?.let { requested.value = it }
    }

    companion object {
        const val SIGHTING = "sighting"
    }
}
