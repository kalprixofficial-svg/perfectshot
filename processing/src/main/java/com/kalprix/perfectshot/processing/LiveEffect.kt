package com.kalprix.perfectshot.processing

import android.graphics.SurfaceTexture
import android.opengl.EGLExt
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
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

        /** With [video], recordings get the look as well, but never the on-screen tools. */
        fun create(video: Boolean, onProblem: (Throwable) -> Unit) =
            LiveEffect(if (video) PREVIEW or VIDEO_CAPTURE else PREVIEW, worker, onProblem)
    }
}

internal class LiveWorker : SurfaceProcessor {
    private val handler = Handler(HandlerThread("live-effect").apply { start() }.looper)
    val executor = Executor { task -> if (!handler.post(task)) Log.w("PerfectShot", "Live effect has stopped") }

    @Volatile var numbers = Look().numbers()
    @Volatile var tools = LiveTools()
    private val noTools = LiveTools()

    private var gl: Gl? = null
    private var program: LookProgram? = null
    private val outputs = mutableMapOf<SurfaceOutput, EGLSurface>()
    private var newest: SurfaceTexture? = null
    private val camera = FloatArray(16)
    private val placed = FloatArray(16)

    private fun ready(): Gl = gl ?: Gl().also {
        gl = it
        program = LookProgram(live = true)
    }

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
        val program = program ?: return
        var fresh = false
        safely("reading a frame") {
            gl.use()
            frames.updateTexImage()
            frames.getTransformMatrix(camera)
            fresh = true
        }
        if (!fresh) return
        for ((output, surface) in outputs.toMap()) {
            var drawn = false
            safely("drawing the live view") {
                output.updateTransformMatrix(placed, camera)
                gl.use(surface)
                val size = output.size
                GLES20.glViewport(0, 0, size.width, size.height)
                val (x, y) = sharpenStep(size.width, size.height)
                program.draw(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture, placed, x, y, numbers, if (output.targets and CameraEffect.VIDEO_CAPTURE == 0) tools else noTools)
                EGLExt.eglPresentationTimeANDROID(EGL14.eglGetCurrentDisplay(), surface, frames.timestamp)
                gl.show(surface)
                drawn = true
            }
            if (!drawn) safely("closing the live view") { outputs.remove(output)?.let(gl::forget) }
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
