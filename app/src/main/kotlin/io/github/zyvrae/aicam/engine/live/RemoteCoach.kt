package io.github.zyvrae.aicam.engine.live

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zyvrae.aicam.coach.CoachResult
import io.github.zyvrae.aicam.coach.CoachTarget
import io.github.zyvrae.aicam.coach.Kind
import io.github.zyvrae.aicam.coach.Thing
import io.github.zyvrae.aicam.engine.CoachEngine
import io.github.zyvrae.aicam.engine.CoachFrame
import io.github.zyvrae.aicam.engine.CoachTimeoutMs
import io.github.zyvrae.aicam.engine.ScanReport
import io.github.zyvrae.aicam.engine.finish.Mood
import io.github.zyvrae.aicam.engine.finish.Scene
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

private const val LongestSide = 1024
private const val LongestReply = 64 * 1024

/**
 * Asks our Worker at [address]. One request per scan, never repeated. The picture exists only in memory and leaves
 * without any metadata. [install] is a random number that keeps the daily share fair.
 */
class RemoteCoach(private val address: String, private val install: () -> String, private val now: () -> ZonedDateTime = ZonedDateTime::now) : CoachEngine {
    override var last by mutableStateOf<ScanReport?>(null); private set
    private val threads = Executors.newCachedThreadPool { Thread(it, "coach").apply { isDaemon = true } }

    override suspend fun find(frame: CoachFrame): CoachResult {
        val start = SystemClock.elapsedRealtime()
        var sent = "none"
        fun note(answer: String, reply: JSONObject? = null) {
            val test = reply?.optJSONObject("test")
            last = ScanReport(
                answer, reply?.optString("provider")?.ifEmpty { null }, SystemClock.elapsedRealtime() - start, reply?.optLong("ms", -1)?.takeIf { it >= 0 }, sent,
                test?.optJSONArray("errors")?.let { e -> (0 until e.length()).joinToString { e.optString(it) } }.orEmpty(),
                reply?.optInt("left", -1)?.takeIf { it >= 0 },
            )
        }
        try {
            val small = withContext(Dispatchers.Default) { shrink(frame.picture) }
            val jpeg = withContext(Dispatchers.Default) { ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray() }
            sent = "${small.width} x ${small.height}, ${jpeg.size / 1024} KB"
            val reply = JSONObject(post(URL("$address/v1/scan?${query(frame, small.width.toFloat() / small.height)}"), jpeg, frame.wish))
            val result = readReply(reply, now())
            note(if (result is CoachResult.Found) "${reply.optString("result")}: ${result.ideas.joinToString { it.subject ?: "no name" }}" else reply.optString("result", "unreadable"), reply)
            return result
        } catch (e: CancellationException) {
            note("cancelled or out of time")
            throw e
        } catch (e: SocketTimeoutException) {
            note("timeout")
            return CoachResult.TimedOut
        } catch (e: IOException) {
            // No network, no route, or a sign-in page in between. The kind only, as the text may name the address.
            note("offline, ${e.javaClass.simpleName}")
            return CoachResult.Offline
        } catch (e: JSONException) {
            note("unreadable")
            return CoachResult.Failed
        }
    }

    private suspend fun post(url: URL, jpeg: ByteArray, wish: String?): String = suspendCancellableCoroutine { wait ->
        val stopped = AtomicBoolean()
        val line = url.openConnection() as HttpURLConnection
        // Closing a connection is network work, which Android forbids on the main thread.
        wait.invokeOnCancellation { stopped.set(true); threads.execute { line.disconnect() } }
        threads.execute {
            try {
                line.requestMethod = "POST"
                // The picture goes to our address and nowhere else.
                line.instanceFollowRedirects = false
                line.useCaches = false
                line.connectTimeout = 5_000
                line.readTimeout = CoachTimeoutMs.toInt()
                line.doOutput = true
                line.setFixedLengthStreamingMode(jpeg.size)
                line.setRequestProperty("Content-Type", "image/jpeg")
                line.setRequestProperty("X-Install-Id", install())
                if (wish != null) line.setRequestProperty("X-Wish", URLEncoder.encode(wish, "UTF-8").replace("+", "%20"))
                // Android's own would name the phone model.
                line.setRequestProperty("User-Agent", "AI Cam")
                line.connect()
                if (stopped.get()) return@execute
                line.outputStream.use { it.write(jpeg) }
                val from = if (line.responseCode >= 400) line.errorStream else line.inputStream
                val text = from?.use { it.readAtMost(LongestReply) }.orEmpty()
                if (wait.isActive) wait.resume(text)
            } catch (e: Exception) {
                if (wait.isActive) wait.resumeWithException(if (e is IOException) e else IOException(e.javaClass.simpleName))
            } finally { line.disconnect() }
        }
    }
}

private fun java.io.InputStream.readAtMost(most: Int): String {
    val out = ByteArrayOutputStream()
    val part = ByteArray(8192)
    while (out.size() < most) { val n = read(part); if (n < 0) break; out.write(part, 0, n) }
    return out.toString("UTF-8")
}

/** At most 1024 px, drawn fresh, on a plain background. */
internal fun shrink(picture: Bitmap): Bitmap {
    val k = minOf(1f, LongestSide.toFloat() / maxOf(picture.width, picture.height))
    val out = Bitmap.createBitmap((picture.width * k).roundToInt().coerceAtLeast(1), (picture.height * k).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(picture, null, RectF(0f, 0f, out.width.toFloat(), out.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
    return out
}

internal fun query(frame: CoachFrame, shape: Float): String {
    fun n(v: Float) = "%.4f".format(Locale.ROOT, v)
    return buildList {
        // The finder has the shape of the picture: the picture is what the finder shows.
        add("shape=${n(shape)}")
        add("front=${if (frame.front) 1 else 0}")
        frame.photo?.let { add("photo=${it.width}x${it.height}") }
        frame.most?.let { add("most=${n(it.coerceIn(1f, 200f))}") }
        // The Worker takes a width and a height. Only their product counts.
        frame.lens?.takeIf { it.zoom in 1f..20f }?.let { l -> add("lens=${n(l.zoom)}"); add("lens_photo=${(l.pixels / 1000).coerceIn(10, 99999)}x1000") }
        if (!frame.autoZoom) add("zoom=1")
        fun k(v: Float) = (v * 1000).roundToInt().coerceIn(0, 1000)
        add("private=${if (frame.privateOnly) 1 else 0}")
        add("people=${if (frame.people) 1 else 0}")
        // Positions only: where someone is, not who. The largest first, as many as the Worker takes.
        frame.faces.sortedByDescending { it.height }.take(12).map { listOf(k(it.left), k(it.top), k(it.right), k(it.bottom)) }
            .filter { (l, t, r, b) -> r > l && b > t }.takeIf { it.isNotEmpty() }?.let { all -> add("faces=" + all.joinToString(";") { it.joinToString(",") }) }
        frame.tap?.let { add("tap=${k(it.x)},${k(it.y)}") }
    }.joinToString("&")
}

/** From the Worker's reply to what the finder understands. Anything odd counts as failed. */
internal fun readReply(reply: JSONObject, now: ZonedDateTime): CoachResult = when (reply.optString("result")) {
    "found", "already_good" -> {
        val ideas = reply.getJSONArray("ideas")
        (0 until ideas.length()).mapNotNull { readIdea(ideas.getJSONObject(it))?.copy(scene = Scene.of(reply.optString("place"))?.name, mood = Mood.of(reply.optString("mood"))?.name) }.takeIf { it.isNotEmpty() }?.let { CoachResult.Found(it) } ?: CoachResult.Failed
    }
    "nothing_found" -> CoachResult.NothingFound(reply.text("tip"))
    "slow_down" -> CoachResult.SlowDown
    "limit_reached" -> CoachResult.LimitReached(againWords(reply.optString("again"), now))
    "switched_off" -> CoachResult.SwitchedOff
    else -> CoachResult.Failed
}

private fun JSONObject.text(name: String) = optString(name).trim().take(80).ifEmpty { null }

private fun readIdea(idea: JSONObject): CoachTarget? {
    val name = idea.text("subject")
    val tip = idea.text("tip")
    val why = idea.optString("reason").trim().take(90).ifEmpty { null }
    val thing = readThing(idea)
    if (idea.optBoolean("already_good")) return CoachTarget(.5f, .5f, 1f, name, tip, good = true, reason = why, thing = thing)
    val crop = idea.getJSONObject("crop")
    val (x, y, w, h) = listOf("x", "y", "width", "height").map { crop.getDouble(it).toFloat() }
    val cx = x + w / 2
    val cy = y + h / 2
    if (w !in .05f..1.001f || h !in .05f..1.001f || cx !in -.2f..1.2f || cy !in -.2f..1.2f) return null
    // The finder and the crop have one shape, so one number says how much closer it is.
    return CoachTarget(cx, cy, (1 / maxOf(w, h)).coerceAtLeast(1f), name, tip, reason = why, thing = thing)
}

/** Where the subject is. Without it, or if it makes no sense, the phone keeps to the crop that came. */
private fun readThing(idea: JSONObject): Thing? {
    val box = idea.optJSONArray("box")?.takeIf { it.length() == 4 } ?: return null
    val (l, t, r, b) = List(4) { box.optDouble(it, -1.0).toFloat() }
    if (listOf(l, t, r, b).any { it !in 0f..1f } || r - l < .005f || b - t < .005f) return null
    return Thing(l, t, r, b, Kind.of(idea.optString("kind")) ?: return null, when (idea.optString("facing")) { "left" -> -1; "right" -> 1; else -> 0 })
}

/** "at 14:05", "tomorrow at 9:00", in the phone's own time. */
internal fun againWords(iso: String, now: ZonedDateTime): String {
    val at = runCatching { Instant.parse(iso).atZone(now.zone as ZoneId) }.getOrNull() ?: return "later"
    val time = at.format(DateTimeFormatter.ofPattern("H:mm", Locale.ROOT))
    return when (at.toLocalDate()) {
        now.toLocalDate() -> "at $time"
        now.toLocalDate().plusDays(1) -> "tomorrow at $time"
        else -> "later"
    }
}
