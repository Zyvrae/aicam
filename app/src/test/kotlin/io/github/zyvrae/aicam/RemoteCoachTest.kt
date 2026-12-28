package io.github.zyvrae.aicam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Size
import io.github.zyvrae.aicam.coach.CoachResult
import io.github.zyvrae.aicam.engine.CoachFrame
import io.github.zyvrae.aicam.engine.LongLens
import io.github.zyvrae.aicam.engine.live.RemoteCoach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The real client against a pretend Worker on this machine. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class RemoteCoachTest {
    private class Ask(val line: String, val headers: Map<String, String>, val body: ByteArray)

    private val server = ServerSocket(0, 20, InetAddress.getLoopbackAddress())
    private val asks = LinkedBlockingQueue<Ask>()
    private val hungUp = CountDownLatch(1)
    /** Status line, extra headers and body. Null keeps the caller waiting. */
    private var answer: Triple<String, String, String>? = Triple("200 OK", "", "")

    init {
        thread(isDaemon = true) {
            while (true) {
                val s = try { server.accept() } catch (e: SocketException) { break }
                thread(isDaemon = true) {
                    s.use {
                        val from = s.getInputStream().buffered()
                        fun line(): String { val b = StringBuilder(); while (true) { val c = from.read(); if (c < 0 || c == 10) break; if (c != 13) b.append(c.toChar()) }; return "$b" }
                        val first = line()
                        val headers = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(":").lowercase() to it.substringAfter(":").trim() }
                        asks += Ask(first, headers, from.readNBytes(headers["content-length"]?.toInt() ?: 0))
                        val a = answer
                        if (a == null) { runCatching { from.read() }; hungUp.countDown() }
                        else s.getOutputStream().apply { write("HTTP/1.1 ${a.first}\r\n${a.second}Content-Length: ${a.third.toByteArray().size}\r\nConnection: close\r\n\r\n${a.third}".toByteArray()); flush() }
                    }
                }
            }
        }
    }
    @After fun close() = server.close()

    private val now = ZonedDateTime.of(2026, 12, 23, 20, 0, 0, 0, ZoneId.of("Asia/Kolkata"))
    private val coach = RemoteCoach("http://127.0.0.1:${server.localPort}", { "0f8fad5b-d9cb-469f-a165-70867728950e" }, { now })
    private val frame = CoachFrame(Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888), true, true, true, Size(3000, 4000), 8f, LongLens(3f, 12_000_000),
        listOf(io.github.zyvrae.aicam.coach.Face(.25f, .1f, .5f, .4f), io.github.zyvrae.aicam.coach.Face(-.1f, -.2f, .1f, 1.1f)), androidx.compose.ui.geometry.Offset(.3f, .2f))
    private fun find(status: String, body: String, f: CoachFrame = frame): CoachResult { answer = Triple(status, "", body); return runBlocking { coach.find(f) } }

    @Test fun `the picture is small, upright and bare, and one request carries what the worker needs`() {
        val found = find("200 OK", File("../contract/scan.json").readText()) as CoachResult.Found
        assertEquals(listOf("Red cabin", "Snowy hills", "Pine tree"), found.ideas.map { it.subject })
        assertNull("an empty tip is no tip", found.ideas[2].tip)
        assertEquals("where the subject is, for the phone's own framings", io.github.zyvrae.aicam.coach.Thing(.62f, .25f, .76f, .4f, io.github.zyvrae.aicam.coach.Kind.Thing), found.ideas[0].thing)
        assertEquals("Nature" to "Calm", found.ideas[0].scene to found.ideas[0].mood)
        val ask = asks.poll(1, TimeUnit.SECONDS)!!
        assertEquals("POST /v1/scan?shape=0.7500&front=1&photo=3000x4000&most=8.0000&lens=3.0000&lens_photo=12000x1000&private=1&people=1&faces=0,0,100,1000;250,100,500,400&tap=300,200 HTTP/1.1", ask.line)
        assertEquals("image/jpeg", ask.headers["content-type"])
        assertEquals("0f8fad5b-d9cb-469f-a165-70867728950e", ask.headers["x-install-id"])
        assertEquals("nothing about the phone", "AI Cam", ask.headers["user-agent"])
        val picture = BitmapFactory.decodeByteArray(ask.body, 0, ask.body.size)
        assertEquals(768 to 1024, picture.width to picture.height)
        assertFalse("no metadata", String(ask.body, Charsets.ISO_8859_1).contains("Exif"))
        assertNull("nothing was asked for", ask.headers["x-wish"])
        assertEquals("a true reason, for later", "The red stands out from the snow", found.ideas[0].reason)
        assertTrue(asks.isEmpty())
        assertEquals("workers_ai", coach.last?.provider)
        assertEquals(24, coach.last?.left)
        assertTrue(coach.last!!.picture.startsWith("768 x 1024"))
        find("200 OK", """{"result":"nothing_found"}""", CoachFrame(frame.picture, true, autoZoom = false, people = false, privateOnly = false, wish = "अम्मा + temple, 100% warm"))
        val second = asks.poll(1, TimeUnit.SECONDS)!!
        assertTrue(second.line.contains("shape=0.7500&front=0&zoom=1&private=0&people=0 "))
        assertEquals("the wish, but never in the address", "अम्मा + temple, 100% warm", java.net.URLDecoder.decode(second.headers["x-wish"]!!.replace("+", "?"), "UTF-8"))
    }

    @Test fun `every answer and every refusal has its own meaning`() {
        assertEquals(CoachResult.NothingFound("Turn on a light"), find("200 OK", """{"result":"nothing_found","tip":"Turn on a light"}"""))
        assertEquals(CoachResult.SlowDown, find("429 Too Many Requests", """{"result":"slow_down","again":"2026-12-23T14:31:00Z"}"""))
        assertEquals("their own time", CoachResult.LimitReached("tomorrow at 5:30"), find("429 Too Many Requests", """{"result":"limit_reached","again":"2026-12-24T00:00:00.000Z"}"""))
        assertEquals(CoachResult.LimitReached("at 20:12"), find("429 Too Many Requests", """{"result":"limit_reached","again":"2026-12-23T14:42:00.000Z"}"""))
        assertEquals(CoachResult.LimitReached("later"), find("429 Too Many Requests", """{"result":"limit_reached"}"""))
        assertEquals(CoachResult.SwitchedOff, find("503 Service Unavailable", """{"result":"switched_off"}"""))
        assertEquals(CoachResult.Failed, find("502 Bad Gateway", """{"result":"failed","test":{"errors":["groq:timeout","workers_ai:busy"]}}"""))
        assertEquals("groq:timeout, workers_ai:busy", coach.last?.errors)
        assertEquals(CoachResult.Failed, find("400 Bad Request", """{"result":"bad_request","why":"numbers"}"""))
        listOf("", "<html>", "[]", "{}", """{"result":"found"}""", """{"result":"found","ideas":[]}""", """{"result":"found","ideas":[{"subject":"x"}]}""",
            """{"result":"found","ideas":[{"crop":{"x":9,"y":0,"width":0.5,"height":0.5}}]}""", """{"result":"found","ideas":[{"crop":{"x":0,"y":0,"width":0,"height":0}}]}""",
        ).forEach { assertEquals(it, CoachResult.Failed, find("200 OK", it)) }
        assertEquals("never a second try", 17, asks.size)
    }

    @Test fun `grades come as settings, within limits, and an old worker is no answer`() {
        fun grade(status: String, body: String, people: Boolean = false) = run { answer = Triple(status, "", body); runBlocking { coach.grade(frame.picture, people, true) } }
        val body = """{"result":"graded","left":7,"provider":"groq","grades":[{"name":"Clean","light":10,"contrast":12},{"name":"Warm evening","warmth":900,"dark_hue":240,"dark_tint":20},{"name":"Nothing"}]}"""
        val got = grade("200 OK", body)!!
        assertEquals(listOf("Clean", "Warm evening"), got.map { it.name })
        assertEquals(.6f, got[1].grade[io.github.zyvrae.aicam.engine.finish.Knob.Warmth]); assertTrue("blue", got[1].grade[io.github.zyvrae.aicam.engine.finish.Tone.Shadows].second < -.2f)
        assertEquals(7, coach.last?.left)
        val ask = asks.poll(1, TimeUnit.SECONDS)!!
        assertEquals("POST /v1/grade?private=1&people=0 HTTP/1.1", ask.line)
        assertFalse("no metadata", String(ask.body, Charsets.ISO_8859_1).contains("Exif"))
        assertEquals("gentler with people", .25f, grade("200 OK", body, true)!![1].grade[io.github.zyvrae.aicam.engine.finish.Knob.Warmth])
        listOf("404 Not Found" to "Not found", "502 Bad Gateway" to """{"result":"failed"}""", "200 OK" to """{"result":"graded","grades":[]}""", "200 OK" to "<html>").forEach { (s, b) -> assertNull(b, grade(s, b)) }
    }

    @Test fun `already good is the view itself`() {
        val found = find("200 OK", """{"result":"already_good","ideas":[{"subject":"Sea","tip":"","already_good":true,"zoom":1,"crop":{"x":0.03,"y":0,"width":1,"height":1}}]}""") as CoachResult.Found
        assertEquals(Triple(.5f, .5f, 1f), found.ideas.single().let { Triple(it.x, it.y, it.zoom) })
        assertTrue(found.ideas.single().good)
    }

    @Test fun `the picture never follows a redirect`() {
        answer = Triple("307 Temporary Redirect", "Location: http://127.0.0.1:${server.localPort}/elsewhere\r\n", "")
        assertEquals(CoachResult.Failed, runBlocking { coach.find(frame) })
        assertEquals(1, asks.size)
    }

    @Test fun `no connection is offline`() {
        val port = ServerSocket(0).use { it.localPort }
        assertEquals(CoachResult.Offline, runBlocking { RemoteCoach("http://127.0.0.1:$port", { "x" }).find(frame) })
    }

    @Test fun `cancel and running out of time stop the request at once`() = runBlocking {
        answer = null
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { coach.find(frame) }
        assertNotNull(asks.poll(5, TimeUnit.SECONDS))
        withTimeout(1000) { job.cancel(); job.join() }
        assertTrue("the line is closed", hungUp.await(3, TimeUnit.SECONDS))
        assertNull(withTimeoutOrNull(300) { coach.find(frame) })
        assertEquals("cancelled or out of time", coach.last?.answer)
    }
}
