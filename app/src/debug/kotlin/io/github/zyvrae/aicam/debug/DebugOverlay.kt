package io.github.zyvrae.aicam.debug

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.zyvrae.aicam.design.Squircle
import io.github.zyvrae.aicam.design.Type
import io.github.zyvrae.aicam.design.Words
import io.github.zyvrae.aicam.screen.finder.FinderState
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** Counts the app's own frames and the ones that came too late to be shown on time. */
object ScreenFrames {
    val drawn = AtomicInteger()
    val late = AtomicInteger()
    @Volatile var worstMs = 0f
    var cameraBase = 0 to 0

    fun reset(finder: FinderState) {
        drawn.set(0); late.set(0); worstMs = 0f
        cameraBase = finder.camera?.stats?.let { it.frames to it.dropped } ?: (0 to 0)
    }

    fun report(finder: FinderState, heat: String): String {
        val c = finder.camera?.stats
        // The camera counts from zero again after a flip or a pause.
        val (f0, d0) = cameraBase.takeIf { c != null && c.frames >= it.first } ?: (0 to 0)
        val camera = if (c == null || !finder.live) "Camera off" else
            "Camera %.0f fps, %d of %d dropped, %s".format(Locale.ROOT, c.fps, c.dropped - d0, c.frames - f0, c.size)
        val app = "App %d of %d late, worst %.0f ms".format(Locale.ROOT, late.get(), drawn.get(), worstMs)
        val f = finder.lastFaces
        val faces = if (f == null) "Faces off" else "Faces ${f.faces.size}, ${f.ms} ms at ${f.side}, the phone's own finder: ${f.theirs ?: "nothing"}"
        val look = finder.change?.let { (ms, by) -> "Look change $ms ms, $by" } ?: "No Look changed yet"
        return "$camera\n$app\n$faces\n$look\n$heat"
    }
}

private fun heat(context: android.content.Context): String {
    if (Build.VERSION.SDK_INT < 29) return "Heat not reported"
    val words = listOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown")
    return "Heat " + words.getOrElse(context.getSystemService(PowerManager::class.java).currentThermalStatus) { "unknown" }
}

fun fullReport(finder: FinderState, context: android.content.Context) =
    "AI Cam ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n" +
        ScreenFrames.report(finder, heat(context)) + "\nLast scan: " + scanReport(finder) + "\nPhoto: ${finder.camera?.photo ?: "unknown"}\n" + finder.capabilities.toString()

fun scanReport(finder: FinderState): String {
    val s = finder.lastScan ?: return "No scan yet"
    val server = s.serverMs?.let { ", $it ms of it in the Worker" }.orEmpty()
    return "${s.answer}\n${s.provider ?: "No AI answered"}, ${s.ms} ms$server\nPicture ${s.picture}" + if (s.errors.isEmpty()) "" else "\nErrors: ${s.errors}"
}

/** Frame rate and dropped frames over the finder. Turned on in the debug tools. */
@Composable
fun DebugOverlay(finder: FinderState) {
    if (!finder.overlay) return
    // Only for comparing. The app frames and focuses with its own finder.
    DisposableEffect(finder) { finder.camera?.compareFaces = true; onDispose { finder.camera?.compareFaces = false } }
    val context = LocalContext.current
    val view = LocalView.current
    var text by androidx.compose.runtime.remember { mutableStateOf("Measuring") }
    DisposableEffect(context) {
        val window = (context as? Activity)?.window
        val thread = HandlerThread("frames").apply { start() }
        val slot = 1e9f / (view.display?.refreshRate ?: 60f)
        val listener = Window.OnFrameMetricsAvailableListener { _, m, missed ->
            if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
            val took = m.getMetric(FrameMetrics.TOTAL_DURATION)
            // Android hands work over to the next slot, so without a stated deadline two slots are still on time.
            val due = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE).toFloat() else slot * 2
            ScreenFrames.drawn.addAndGet(1 + missed)
            if (took > due) ScreenFrames.late.incrementAndGet()
            ScreenFrames.worstMs = maxOf(ScreenFrames.worstMs, took / 1e6f)
        }
        ScreenFrames.reset(finder)
        window?.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
        onDispose { window?.removeOnFrameMetricsAvailableListener(listener); thread.quitSafely() }
    }
    LaunchedEffect(finder) { while (true) { text = ScreenFrames.report(finder, heat(context)); delay(1000) } }
    Words(
        text, Type.Button,
        Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 20.dp, top = 68.dp)
            .background(Color(0xCC000000), Squircle(12.dp)).padding(10.dp),
        align = TextAlign.Start,
    )
}
