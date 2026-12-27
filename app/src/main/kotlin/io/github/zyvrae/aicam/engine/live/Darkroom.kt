package io.github.zyvrae.aicam.engine.live

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import io.github.zyvrae.aicam.engine.finish.Cube
import io.github.zyvrae.aicam.engine.finish.Edges
import io.github.zyvrae.aicam.engine.finish.Finish
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Draws Looks on the graphics chip with OpenGL ES 3, which works from Android 8 on, on a thread of its own. The photo and the
 * table stay on the chip, so a new strength only draws. Gives null where the chip cannot do it, or does not do it exactly like
 * [Finish.look], which makes the saved photo: that is tried out once before the first use.
 */
class Darkroom(private val shader: () -> String) {
    private val lane = Executors.newSingleThreadExecutor { Thread(it, "darkroom").apply { isDaemon = true } }
    private val own = lane.asCoroutineDispatcher()
    /** Chances left. A chip that failed twice is not asked again. */
    private var chances = 2
    private var tried = false

    private var display: EGLDisplay? = null
    private var context: EGLContext? = null
    private var surface: EGLSurface? = null
    private val programs = IntArray(2)
    /** The photo, the table, and the photo with its Look but without its edges. */
    private val textures = IntArray(3)
    private val frames = IntArray(2)
    private var last = 0
    private var most = 0
    private var photo: Bitmap? = null
    private var cube: Cube? = null
    private var width = 0
    private var height = 0

    suspend fun draw(made: Bitmap, look: Cube?, strength: Float, edges: Edges): Bitmap? = withContext(own) {
        if (chances == 0) return@withContext null
        try {
            if (context == null) open()
            if (!tried) { if (!honest()) { chances = 0; close(); return@withContext null }; tried = true }
            if (made.width > most || made.height > most) null else paint(made, look, strength, edges)
        } catch (e: Exception) { chances--; close(); null } catch (e: LinkageError) { chances = 0; null } catch (e: OutOfMemoryError) { close(); null }
    }

    /** Gives the memory back. The next photo starts it again. */
    fun rest() = lane.execute { close() }

    private fun must(what: String, fine: Boolean) { if (!fine) throw IllegalStateException(what) }

    private fun open() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        must("no display", display != null && display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, v, 0, v, 1))
        val found = arrayOfNulls<EGLConfig>(1)
        // 0x40: OpenGL ES 3.
        val want = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE)
        must("no OpenGL ES 3", EGL14.eglChooseConfig(display, want, 0, found, 0, 1, v, 0) && v[0] > 0)
        context = EGL14.eglCreateContext(display, found[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        surface = EGL14.eglCreatePbufferSurface(display, found[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        must("no context", context != null && context != EGL14.EGL_NO_CONTEXT && surface != null && surface != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, surface, surface, context))
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, v, 0); most = v[0]
        val source = shader()
        programs[0] = program(source, 0); programs[1] = program(source, 1)
        GLES30.glGenTextures(3, textures, 0)
        GLES30.glGenFramebuffers(2, frames, 0)
        GLES30.glDisable(GLES30.GL_DITHER); GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun program(source: String, pass: Int): Int {
        fun part(kind: Int, text: String): Int {
            val s = GLES30.glCreateShader(kind)
            GLES30.glShaderSource(s, text); GLES30.glCompileShader(s)
            val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
            must("shader: ${GLES30.glGetShaderInfoLog(s)}", ok[0] == 1)
            return s
        }
        val p = GLES30.glCreateProgram()
        // One triangle that covers everything.
        val all = part(GLES30.GL_VERTEX_SHADER, "#version 300 es\nvoid main() { gl_Position = vec4(gl_VertexID == 1 ? 3. : -1., gl_VertexID == 2 ? 3. : -1., 0., 1.); }")
        val look = part(GLES30.GL_FRAGMENT_SHADER, source.replaceFirst("\n", "\n#define PASS $pass\n"))
        GLES30.glAttachShader(p, all); GLES30.glAttachShader(p, look); GLES30.glLinkProgram(p)
        GLES30.glDeleteShader(all); GLES30.glDeleteShader(look)
        val ok = IntArray(1); GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        must("program: ${GLES30.glGetProgramInfoLog(p)}", ok[0] == 1)
        return p
    }

    private fun put(kind: Int, texture: Int, filter: Int) {
        GLES30.glBindTexture(kind, texture)
        GLES30.glTexParameteri(kind, GLES30.GL_TEXTURE_MIN_FILTER, filter); GLES30.glTexParameteri(kind, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        for (edge in intArrayOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_TEXTURE_WRAP_R)) GLES30.glTexParameteri(kind, edge, GLES30.GL_CLAMP_TO_EDGE)
    }

    private fun paint(made: Bitmap, look: Cube?, strength: Float, edges: Edges): Bitmap {
        if (photo !== made) {
            photo = null
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            put(GLES30.GL_TEXTURE_2D, textures[0], GLES30.GL_NEAREST)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, made, 0)
            if (made.width != width || made.height != height) {
                put(GLES30.GL_TEXTURE_2D, textures[2], GLES30.GL_NEAREST)
                // Ten bits, so nothing is lost between the two passes.
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGB10_A2, made.width, made.height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_INT_2_10_10_10_REV, null)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frames[0])
                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, textures[2], 0)
                must("no room to draw", GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE)
                if (last != 0) GLES30.glDeleteRenderbuffers(1, intArrayOf(last), 0)
                last = IntArray(1).also { GLES30.glGenRenderbuffers(1, it, 0) }[0]
                GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, last)
                GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_RGBA8, made.width, made.height)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frames[1])
                GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, last)
                must("no room to draw", GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE)
                width = made.width; height = made.height
            }
            photo = made
        }
        // Even without a Look something has to be bound, as the program asks for a table.
        val table = look ?: cube ?: Plain
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        if (cube !== table) {
            put(GLES30.GL_TEXTURE_3D, textures[1], GLES30.GL_LINEAR)
            val values = ByteBuffer.allocateDirect(table.values.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(table.values) }
            GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB16F, table.side, table.side, table.side, 0, GLES30.GL_RGB, GLES30.GL_FLOAT, values)
            cube = table
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, textures[1])
        GLES30.glViewport(0, 0, width, height)
        for (pass in 0..1) {
            val p = programs[pass]
            fun at(name: String) = GLES30.glGetUniformLocation(p, name)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frames[pass])
            GLES30.glUseProgram(p)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[if (pass == 0) 0 else 2])
            GLES30.glUniform1i(at("photo"), 0); GLES30.glUniform1i(at("cube"), 1)
            GLES30.glUniform1f(at("side"), table.side.toFloat()); GLES30.glUniform1f(at("much"), if (look == null) 0f else strength.coerceIn(0f, 1f))
            GLES30.glUniform1f(at("sharp"), edges.sharp); GLES30.glUniform1f(at("core"), edges.core)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }
        val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
        val error = GLES30.glGetError()
        must("OpenGL error $error", error == GLES30.GL_NO_ERROR)
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels); setHasAlpha(false) }
    }

    /** Draws a small pattern on the chip and with the processor. They may differ by a step or two of 255, not more. */
    private fun honest(): Boolean {
        val side = 48
        val test = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        test.setPixels(IntArray(side * side) { i -> val x = i % side; val y = i / side; -0x1000000 or (x * 5 shl 16) or (y * 5 shl 8) or ((x / 6 + y / 6) % 2 * 200 + 20) }, 0, side, 0, 0, side, side)
        val cube = Cube(5, FloatArray(5 * 5 * 5 * 3) { i -> val at = i / 3; val v = floatArrayOf((at % 5) / 4f, (at / 5 % 5) / 4f, (at / 25) / 4f); if (i % 3 == 0) v[0] * v[0] else if (i % 3 == 1) (v[1] + v[0]) / 2 else 1 - v[2] })
        val edges = Edges(.5f, .004f)
        val drawn = paint(test, cube, .8f, edges)
        val right = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        Finish.look(BitmapPixels(test, right), cube, .8f, edges)
        val a = IntArray(side * side).also { drawn.getPixels(it, 0, side, 0, 0, side, side) }; val b = IntArray(side * side).also { right.getPixels(it, 0, side, 0, 0, side, side) }
        return a.indices.all { i -> (0..16 step 8).all { abs((a[i] shr it and 255) - (b[i] shr it and 255)) <= 3 } }
    }

    private fun close() {
        if (display != null) runCatching {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != null) EGL14.eglDestroySurface(display, surface)
            // Everything in it goes with it.
            if (context != null) EGL14.eglDestroyContext(display, context)
            // Compose draws through the same display, so it is not ended here.
            EGL14.eglReleaseThread()
        }
        display = null; context = null; surface = null
        photo = null; cube = null; width = 0; height = 0; last = 0
    }

    private companion object { val Plain = Cube(2, FloatArray(24) { i -> (i / 3 shr i % 3 and 1).toFloat() }) }
}
