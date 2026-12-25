package pk.savte.field.ui.targets

import android.net.Uri
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import pk.savte.field.platform.PhotoFiles
import pk.savte.field.ui.components.GlyphButton
import pk.savte.field.ui.components.Glyphs
import pk.savte.field.ui.theme.Field

/** A camera with one job: a side-on picture of a vehicle, which is the view the matching model handles best. */
@Composable
fun CameraScreen(onPhoto: (Uri) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val preview = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(context)
        val main = ContextCompat.getMainExecutor(context)
        var closed = false
        future.addListener({
            if (closed) return@addListener
            try {
                val provider = future.get()
                val finder = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                provider.unbindAll()
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, finder, capture)
                ready = true
            } catch (_: Exception) {
                problem = "The camera is not available. Close other apps that use it, or pick a photo from the gallery."
            }
        }, main)
        onDispose {
            closed = true
            if (future.isDone) runCatching { future.get().unbindAll() }
        }
    }

    fun shoot() {
        if (!ready || busy) return
        busy = true
        val file = PhotoFiles.temporary(context)
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = onPhoto(Uri.fromFile(file))
                override fun onError(exception: ImageCaptureException) {
                    busy = false
                    problem = "The photo was not saved. Try again."
                }
            },
        )
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ preview }, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) { corners() }
        GlyphButton(Glyphs.Close, "Close camera", onClose, Modifier.statusBarsPadding().padding(10.dp), tint = Color.White, fill = Color(0x99000000))
        Text(
            problem ?: "Fit the whole vehicle in the frame, side-on if you can", Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 32.dp, end = 32.dp, bottom = 138.dp),
            style = Field.type.titleSmall, color = Color.White, textAlign = TextAlign.Center,
        )
        val press by animateFloatAsState(if (busy) 0.78f else 1f, label = "shutter")
        Box(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 36.dp).size(80.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.3f))
                .clickable(enabled = ready && !busy, role = Role.Button) { shoot() }.semantics { contentDescription = "Take photo" },
            Alignment.Center,
        ) { Box(Modifier.size(62.dp).graphicsLayer { scaleX = press; scaleY = press }.clip(CircleShape).background(if (ready) Color.White else Color.Gray)) }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.corners() {
    val w = size.width * 0.86f
    val h = w * 0.62f
    val o = Offset((size.width - w) / 2, (size.height - h) * 0.42f)
    val arm = 30.dp.toPx()
    val t = 3.dp.toPx()
    val c = Color(0xFFFFB238)
    for (x in listOf(0f, 1f)) for (y in listOf(0f, 1f)) {
        val p = Offset(o.x + w * x, o.y + h * y)
        drawRect(c, Offset(if (x == 0f) p.x else p.x - arm, p.y - t / 2), Size(arm, t))
        drawRect(c, Offset(p.x - t / 2, if (y == 0f) p.y else p.y - arm), Size(t, arm))
    }
}
