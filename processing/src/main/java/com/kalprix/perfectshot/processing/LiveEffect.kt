package com.kalprix.perfectshot.processing

import android.graphics.SurfaceTexture
import android.opengl.EGLExt
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.ProcessingException
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import com.kalprix.perfectshot.settings.Look
import java.util.concurrent.Executor
import kotlin.math.max

/** Puts the look and the on-screen tools onto the live view, on the graphics chip. */
class LiveEffect private constructor(targets: Int, worker: LiveWorker, onProblem: (Throwable) -> Unit) :
    CameraEffect(targets, worker.executor, worker, { onProblem(it) }) {

    companion object {
        private val worker by lazy { LiveWorker() }

        /** Changes what is drawn from the next frame on. */
        fun show(look: Look, tools: LiveTools) {
            worker.numbers = look.numbers()
            worker.tools = tools
        }

        /** Steadies the picture from the next frame on, or with null leaves it alone. */
        fun steady(steadier: Steadier?) {
            worker.steadier = steadier
        }

        /** Also draws chosen frames onto [surface], for a time-lapse. [showAt] gives a frame's place in the video, or null to skip it. */
        fun film(surface: Surface, width: Int, height: Int, mirrored: Boolean, showAt: (Long) -> Long?) =
            worker.executor.execute { worker.film(surface, width, height, mirrored, showAt) }

        /** [then] runs once no more frames will be drawn. */
        fun stopFilming(then: () -> Unit) = worker.executor.execute {
            worker.stopFilming()
            then()
        }

        /** With [video], recordings get everything that is shown, so [show] must then be given no tools. */
        fun create(video: Boolean, onProblem: (Throwable) -> Unit) =
            LiveEffect(if (video) PREVIEW or VIDEO_CAPTURE else PREVIEW, worker, onProblem)
    }
}

internal class LiveWorker : SurfaceProcessor {
    private val handler = Handler(HandlerThread("live-effect").apply { start() }.looper)
    val executor = Executor { task -> if (!handler.post(task)) Log.w("PerfectShot", "Live effect has stopped") }

    @Volatile var numbers = Look().numbers()
    @Volatile var tools = LiveTools()
    @Volatile var steadier: Steadier? = null

    private var gl: Gl? = null
    private val programs = mutableMapOf<Pair<Boolean, Boolean>, LookProgram>()
    private val direct = FloatArray(16)
    private val outputs = mutableMapOf<SurfaceOutput, EGLSurface>()
    private var newest: SurfaceTexture? = null
    private val camera = FloatArray(16)
    private val placed = FloatArray(16)
    private val inverse = FloatArray(16)
    private val place = FloatArray(16)
    private var film: Film? = null

    private class Film(val window: EGLSurface, val width: Int, val height: Int, val place: FloatArray, val showAt: (Long) -> Long?)

    fun film(surface: Surface, width: Int, height: Int, mirrored: Boolean, showAt: (Long) -> Long?) {
        stopFilming()
        safely("starting a time-lapse") {
            val upright = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
            if (mirrored) {
                // The live view of a front camera is a mirror; a video shouldn't be.
                Matrix.translateM(upright, 0, 1f, 0f, 0f)
                Matrix.scaleM(upright, 0, -1f, 1f, 1f)
            }
            film = Film(ready().window(surface), width, height, upright, showAt)
        }
    }

    fun stopFilming() {
        film?.let { safely("ending a time-lapse") { gl?.forget(it.window) } }
        film = null
    }

    private fun ready(): Gl = gl ?: Gl().also {
        gl = it
        // Made ready now, so that a phone that can't run looks says so at once.
        program(detail = false, moving = false)
    }

    private fun program(detail: Boolean, moving: Boolean) =
        programs.getOrPut(detail to moving) { LookProgram(live = true, detail = detail, moving = moving) }

    override fun onInputSurface(request: SurfaceRequest) {
        try {
            ready().use()
        } catch (e: GlProblem) {
            Log.e("PerfectShot", "Live effect can't start", e)
            request.willNotProvideSurface()
            throw ProcessingException() // CameraX passes this on, and the app goes on without looks.
        }
        val texture = Gl.texture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        val frames = SurfaceTexture(texture)
        frames.setDefaultBufferSize(request.resolution.width, request.resolution.height)
        val surface = Surface(frames)
        newest = frames
        frames.setOnFrameAvailableListener({ if (it === newest) draw(it, texture) }, handler)
        request.provideSurface(surface, executor) {
            frames.setOnFrameAvailableListener(null)
            if (newest === frames) newest = null
            surface.release()
            frames.release()
            safely("letting go of the camera picture") {
                gl?.use()
                GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
            }
        }
    }

    override fun onOutputSurface(output: SurfaceOutput) {
        val surface = output.getSurface(executor) {
            safely("closing the live view") { outputs.remove(output)?.let { gl?.forget(it) } }
            output.close()
        }
        try {
            outputs[output] = ready().window(surface)
        } catch (e: GlProblem) {
            // Usually the screen closed a moment ago, which is harmless: a new one brings a new surface.
            val stillThere = surface.isValid
            Log.w("PerfectShot", "Live view not ready (surface there: $stillThere)", e)
            output.close()
            if (stillThere) throw ProcessingException()
        }
    }

    /** The screen can vanish at any moment, so tidying up must never bring the app down. */
    private inline fun safely(what: String, step: () -> Unit) {
        try {
            step()
        } catch (e: GlProblem) {
            Log.w("PerfectShot", "Problem while $what", e)
        } catch (e: RuntimeException) {
            Log.w("PerfectShot", "Problem while $what", e)
        }
    }

    private fun draw(frames: SurfaceTexture, texture: Int) {
        val gl = gl ?: return
        var fresh = false
        safely("reading a frame") {
            gl.use()
            frames.updateTexImage()
            frames.getTransformMatrix(camera)
            fresh = true
        }
        if (!fresh) return
        // Worked out once for each frame, so that the screen and the recording always match.
        val steadier = steadier
        val motion = steadier?.matrix(sensorTime(frames.timestamp, SystemClock.elapsedRealtimeNanos(), System.nanoTime()))
            ?: Steadier.STILL
        val moving = steadier != null
        if (moving) Matrix.invertM(inverse, 0, camera, 0)
        val numbers = numbers
        val sharp = numbers.sharpness != 0f
        for ((output, surface) in outputs.toMap()) {
            var drawn = false
            safely("drawing the live view") {
                output.updateTransformMatrix(placed, camera)
                gl.use(surface)
                if (moving) Matrix.multiplyMM(place, 0, inverse, 0, placed, 0)
                val size = output.size
                GLES20.glViewport(0, 0, size.width, size.height)
                val (x, y) = sharpenStep(size.width, size.height)
                val tools = tools
                program(detail = sharp || tools.peakingAbove != null, moving = moving)
                    .draw(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture, if (moving) camera else placed, x, y, numbers, tools, place, motion)
                EGLExt.eglPresentationTimeANDROID(EGL14.eglGetCurrentDisplay(), surface, frames.timestamp)
                gl.show(surface)
                drawn = true
            }
            if (!drawn) safely("closing the live view") { outputs.remove(output)?.let(gl::forget) }
        }
        val film = film
        val showAt = film?.showAt(frames.timestamp)
        if (film != null && showAt != null) {
            safely("filming a time-lapse") {
                gl.use(film.window)
                GLES20.glViewport(0, 0, film.width, film.height)
                val (x, y) = sharpenStep(film.width, film.height)
                if (!moving) Matrix.multiplyMM(direct, 0, camera, 0, film.place, 0)
                program(detail = sharp, moving = moving)
                    .draw(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture, if (moving) camera else direct, x, y, numbers, LiveTools(), film.place, motion)
                EGLExt.eglPresentationTimeANDROID(EGL14.eglGetCurrentDisplay(), film.window, showAt)
                gl.show(film.window)
            }
        }
    }
}

/**
 * Sharpening looks the same distance across the picture whatever its size, so that a large photo
 * matches the smaller live view.
 */
internal fun sharpenStep(width: Int, height: Int): Pair<Float, Float> {
    val pixels = max(1f, minOf(width, height) / 1080f)
    return pixels / width to pixels / height
}
