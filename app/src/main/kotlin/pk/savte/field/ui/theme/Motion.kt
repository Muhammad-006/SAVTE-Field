package pk.savte.field.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** One set of timings, so every screen moves the same way. */
object Motion {
    val Out = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val In = CubicBezierEasing(0.5f, 0f, 0.9f, 0.4f)
    const val QUICK = 160
    const val NORMAL = 280
    const val SLOW = 620
    fun <T> enter(): FiniteAnimationSpec<T> = tween(NORMAL, easing = Out)
    fun <T> exit(): FiniteAnimationSpec<T> = tween(QUICK, easing = In)
    fun <T> settle(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
}

/** True when the phone's "remove animations" setting is on. Looping motion checks this and stays still. */
@Composable
fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}
