package pk.savte.field.data.session

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Settings(
    val theme: String = "SYSTEM",
    val notify: Boolean = true,
    val background: Boolean = true,
    val attachLocation: Boolean = false,
    val lockAfterMinutes: Int = 1,
    val lastServer: String = "",
    val lastUsername: String = "",
    val askedToNotify: Boolean = false,
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = Settings().let { d ->
        MutableStateFlow(
            Settings(
                prefs.getString("theme", d.theme) ?: d.theme, prefs.getBoolean("notify", d.notify), prefs.getBoolean("background", d.background),
                prefs.getBoolean("location", d.attachLocation), prefs.getInt("lockAfter", d.lockAfterMinutes), prefs.getString("server", "").orEmpty(),
                prefs.getString("username", "").orEmpty(), prefs.getBoolean("asked", false),
            ),
        )
    }
    val settings: StateFlow<Settings> = state.asStateFlow()

    fun update(change: (Settings) -> Settings) {
        val s = change(state.value)
        state.value = s
        prefs.edit().putString("theme", s.theme).putBoolean("notify", s.notify).putBoolean("background", s.background).putBoolean("location", s.attachLocation)
            .putInt("lockAfter", s.lockAfterMinutes).putString("server", s.lastServer).putString("username", s.lastUsername).putBoolean("asked", s.askedToNotify).apply()
    }
}
