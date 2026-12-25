package pk.savte.field.domain.logic

import pk.savte.field.domain.model.ArrivalWindow
import kotlin.math.max
import kotlin.math.roundToInt

/** When a vehicle that left one camera should reach the next. Same formula as the SAVTE command node. */
object WindowCalculator {
    const val BUFFER_S = 3.0
    const val SPEED_ERROR = 0.25
    const val SLOW_KMH = 30.0
    const val FAST_KMH = 75.0

    data class Travel(val earliestS: Double, val latestS: Double)

    fun travel(distanceM: Double, speedKmh: Double? = null): Travel {
        require(distanceM > 0) { "Distance must be positive" }
        val slow = speedKmh?.times(1 - SPEED_ERROR) ?: SLOW_KMH
        val fast = speedKmh?.times(1 + SPEED_ERROR) ?: FAST_KMH
        return Travel(
            earliestS = max(distanceM / (fast / 3.6) - BUFFER_S, 1.0),
            latestS = distanceM / (slow / 3.6) + BUFFER_S,
        )
    }
}

enum class WindowPhase { APPROACHING, OPEN, CLOSED }

/** What a window means at one moment. */
data class WindowView(
    val phase: WindowPhase,
    /** Milliseconds to the next change: opening while approaching, closing while open. */
    val remainingMs: Long,
    /** 0 at departure, 1 when the window closes. */
    val progress: Float,
    /** Where the opening sits on the same scale. */
    val opensAt: Float,
    /** The stretch of road, 0..1 from the last camera, the vehicle can be on right now. */
    val roadFrom: Float,
    val roadTo: Float,
)

fun ArrivalWindow.at(now: Long): WindowView {
    val total = (endAt - departedAt).coerceAtLeast(1).toFloat()
    val elapsed = (now - departedAt).coerceAtLeast(0)
    val buffer = (WindowCalculator.BUFFER_S * 1000).toLong()
    val fastest = (startAt - departedAt + buffer).coerceAtLeast(1).toFloat()
    val slowest = (endAt - departedAt - buffer).coerceAtLeast(1).toFloat()
    val phase = when {
        now < startAt -> WindowPhase.APPROACHING
        now <= endAt -> WindowPhase.OPEN
        else -> WindowPhase.CLOSED
    }
    return WindowView(
        phase = phase,
        remainingMs = when (phase) {
            WindowPhase.APPROACHING -> startAt - now
            WindowPhase.OPEN -> endAt - now
            WindowPhase.CLOSED -> 0
        },
        progress = (elapsed / total).coerceIn(0f, 1f),
        opensAt = ((startAt - departedAt) / total).coerceIn(0f, 1f),
        roadFrom = (elapsed / slowest).coerceIn(0f, 1f),
        roadTo = (elapsed / fastest).coerceIn(0f, 1f),
    )
}

/** "0:42", "12:05". Rounds up, so a countdown reaches 0:00 only when it is over. */
fun countdown(ms: Long): String {
    val s = ((ms + 999) / 1000).coerceAtLeast(0)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

fun ago(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 5 -> "just now"
        s < 60 -> "$s s ago"
        s < 3600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        else -> "${s / 86_400} d ago"
    }
}

fun percent(score: Double) = "${(score * 100).roundToInt()}%"
