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
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import com.kalprix.perfectshot.settings.Look
import java.util.concurrent.Executor
import kotlin.math.max

/** Puts the look and the on-screen tools onto the live view, on the graphics chip. */
class LiveEffect private constructor(worker: LiveWorker, onProblem: (Throwable) -> Unit) :
    CameraEffect(PREVIEW, worker.executor, worker, { onProblem(it) }) {

    companion object {
        private val worker by lazy { LiveWorker() }

        /** Changes what is drawn from the next frame on. */
        fun show(look: Look, tools: LiveTools) {
            worker.numbers = look.numbers()
            worker.tools = tools
        }

        fun create(onProblem: (Throwable) -> Unit) = LiveEffect(worker, onProblem)
    }
}

internal class LiveWorker : SurfaceProcessor {
    private val handler = Handler(HandlerThread("live-effect").apply { start() }.looper)
    val executor = Executor { task -> if (!handler.post(task)) Log.w("PerfectShot", "Live effect has stopped") }

    @Volatile var numbers = Look().numbers()
    @Volatile var tools = LiveTools()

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
            request.willNotProvideSurface()
            throw e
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
            gl?.use()
            GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
        }
    }

    override fun onOutputSurface(output: SurfaceOutput) {
        val surface = output.getSurface(executor) {
            outputs.remove(output)?.let { gl?.forget(it) }
            output.close()
        }
        try {
            outputs[output] = ready().window(surface)
        } catch (e: GlProblem) {
            output.close()
            throw e
        }
    }

    private fun draw(frames: SurfaceTexture, texture: Int) {
        val gl = gl ?: return
        val program = program ?: return
        try {
            gl.use()
            frames.updateTexImage()
            frames.getTransformMatrix(camera)
        } catch (e: RuntimeException) {
            Log.w("PerfectShot", "Live frame skipped", e)
            return
        }
        for ((output, surface) in outputs.toMap()) {
            try {
                output.updateTransformMatrix(placed, camera)
                gl.use(surface)
                val size = output.size
                GLES20.glViewport(0, 0, size.width, size.height)
                val (x, y) = sharpenStep(size.width, size.height)
                program.draw(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture, placed, x, y, numbers, tools)
                EGLExt.eglPresentationTimeANDROID(EGL14.eglGetCurrentDisplay(), surface, frames.timestamp)
                gl.show(surface)
            } catch (e: GlProblem) {
                Log.w("PerfectShot", "Live view surface lost", e)
                outputs.remove(output)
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
