package com.kalprix.perfectshot.processing

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.Matrix
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

internal class GlProblem(message: String) : Exception(message)

/** A small private workspace on the graphics chip. Use it only on the thread that made it. */
internal class Gl(version: Int = 2) {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val nowhere: EGLSurface

    init {
        val number = IntArray(2)
        if (!EGL14.eglInitialize(display, number, 0, number, 1)) throw GlProblem("Graphics could not start")
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, if (version == 3) EGLExt.EGL_OPENGL_ES3_BIT_KHR else EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, count, 0)
        config = found[0] ?: throw GlProblem("No suitable graphics mode")
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, version, EGL14.EGL_NONE), 0,
        )
        nowhere = EGL14.eglCreatePbufferSurface(
            display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        if (context == EGL14.EGL_NO_CONTEXT || nowhere == EGL14.EGL_NO_SURFACE) throw GlProblem("Graphics workspace refused")
        use(nowhere)
    }

    fun use(surface: EGLSurface = nowhere) {
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw GlProblem("Graphics surface lost")
    }

    fun window(surface: Surface): EGLSurface {
        // Some graphics drivers crash, rather than refuse, when the screen has just closed.
        if (!surface.isValid) throw GlProblem("The screen has already closed")
        val made = try {
            EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        } catch (e: IllegalArgumentException) {
            throw GlProblem("The screen has already closed")
        }
        if (made == null || made == EGL14.EGL_NO_SURFACE) throw GlProblem("Could not draw to the screen")
        return made
    }

    fun show(surface: EGLSurface) = EGL14.eglSwapBuffers(display, surface)

    fun forget(surface: EGLSurface) {
        use()
        EGL14.eglDestroySurface(display, surface)
    }

    /** Ends the workspace, but leaves the shared display alone, as other parts of the app use it. */
    fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, nowhere)
        EGL14.eglDestroyContext(display, context)
    }

    companion object {
        /** A rectangle covering everything, as x, y pairs. */
        val CORNERS: FloatBuffer = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

        fun program(vertex: String, fragment: String): Int {
            fun compile(kind: Int, text: String): Int {
                val shader = GLES20.glCreateShader(kind)
                GLES20.glShaderSource(shader, text)
                GLES20.glCompileShader(shader)
                val ok = IntArray(1)
                GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0)
                if (ok[0] == 0) throw GlProblem("Shader: " + GLES20.glGetShaderInfoLog(shader))
                return shader
            }
            val program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, compile(GLES20.GL_VERTEX_SHADER, vertex))
            GLES20.glAttachShader(program, compile(GLES20.GL_FRAGMENT_SHADER, fragment))
            GLES20.glLinkProgram(program)
            val ok = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) throw GlProblem("Program: " + GLES20.glGetProgramInfoLog(program))
            return program
        }

        fun texture(target: Int): Int {
            val id = IntArray(1)
            GLES20.glGenTextures(1, id, 0)
            GLES20.glBindTexture(target, id[0])
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            return id[0]
        }

        fun check(what: String) {
            val error = GLES20.glGetError()
            if (error != GLES20.GL_NO_ERROR) throw GlProblem("$what: graphics error $error")
        }
    }
}

/**
 * The colour program, reading either the live camera or a photo. [live] adds the on-screen tools.
 * [detail] also looks at each spot's neighbours, for sharpening and peaking, and [moving] steadies
 * the picture. Both cost a lot at 30 frames a second, so they are left out when not needed.
 */
internal class LookProgram(private val live: Boolean, detail: Boolean = true, private val moving: Boolean = false) {
    private val id = Gl.program(VERTEX, fragment(live, detail, moving))
    private fun at(name: String) = GLES20.glGetUniformLocation(id, name)
    private val corner = GLES20.glGetAttribLocation(id, "aCorner")
    private val uMatrix = at("uMatrix")
    private val uStep = at("uStep")
    private val uGain = at("uGain")
    private val uTone = at("uTone")
    private val uMore = at("uMore")
    private val uTools = at("uTools")
    private val uSource = at("uSource")
    private val uPlace = at("uPlace")
    private val uMotion = at("uMotion")

    /** [stepX] and [stepY] are how far apart sharpening looks, in picture coordinates. */
    /**
     * [place] takes the finished picture to the upright one, [motion] steadies it there, and [matrix]
     * takes that to where the camera stored it. Without [moving], [matrix] does all of it.
     */
    fun draw(
        target: Int, texture: Int, matrix: FloatArray, stepX: Float, stepY: Float, n: LookNumbers, tools: LiveTools?,
        place: FloatArray = AS_IT_IS, motion: FloatArray = Steadier.STILL,
    ) {
        GLES20.glUseProgram(id)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(target, texture)
        GLES20.glUniform1i(uSource, 0)
        GLES20.glUniformMatrix4fv(uMatrix, 1, false, matrix, 0)
        if (moving) {
            GLES20.glUniformMatrix4fv(uPlace, 1, false, place, 0)
            GLES20.glUniformMatrix3fv(uMotion, 1, false, motion, 0)
        }
        GLES20.glUniform2f(uStep, stepX, stepY)
        GLES20.glUniform3f(uGain, n.red, n.green, n.blue)
        GLES20.glUniform4f(uTone, n.contrast, n.saturation, n.highlights, n.shadows)
        GLES20.glUniform2f(uMore, n.fade, n.sharpness)
        if (tools != null) {
            GLES20.glUniform3f(uTools, tools.zebraFrom ?: 2f, if (tools.clipping) 1f else 0f, tools.peakingAbove ?: 9f)
        }
        GLES20.glEnableVertexAttribArray(corner)
        GLES20.glVertexAttribPointer(corner, 2, GLES20.GL_FLOAT, false, 0, Gl.CORNERS)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(corner)
    }

    private companion object {
        val AS_IT_IS = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

        const val VERTEX = """
attribute vec2 aCorner;
uniform mat4 uMatrix;
varying vec2 vAt;
void main() {
    gl_Position = vec4(aCorner, 0.0, 1.0);
    vAt = aCorner * 0.5 + 0.5;
}
"""

        fun fragment(live: Boolean, detail: Boolean, moving: Boolean) = (if (live) "#extension GL_OES_EGL_image_external : require\n" else "") + """
precision highp float;
varying vec2 vAt;
uniform mat4 uMatrix;
uniform mat4 uPlace;
uniform mat3 uMotion;
uniform vec2 uStep;
uniform ${if (live) "samplerExternalOES" else "sampler2D"} uSource;
$LOOK_SHADER
vec3 pick(vec2 at) {
    vec2 found = clamp(at, 0.0, 1.0);
    ${if (moving) MOVE else ""}
    return texture2D(uSource, (uMatrix * vec4(found, 0.0, 1.0)).xy).rgb;
}
""" + (if (live) TOOLS else "") + """
void main() {
    vec3 c = pick(vAt);
    ${if (detail) NEIGHBOURS else "vec3 up = c, down = c, left = c, right = c;"}
    vec3 done = look(c, (up + down + left + right) * 0.25);
    ${if (live) "done = tools(c, done, up, down, left, right);" else ""}
    gl_FragColor = vec4(done, 1.0);
}
"""

        const val MOVE = """
    vec3 there = uMotion * vec3((uPlace * vec4(found, 0.0, 1.0)).xy, 1.0);
    found = clamp(there.xy / there.z, 0.0, 1.0);
"""

        const val NEIGHBOURS = """
    vec3 up = pick(vAt + vec2(0.0, uStep.y));
    vec3 down = pick(vAt - vec2(0.0, uStep.y));
    vec3 left = pick(vAt - vec2(uStep.x, 0.0));
    vec3 right = pick(vAt + vec2(uStep.x, 0.0));
"""

        /** Judged on the camera's own picture, before the look, because that is what can be saved. */
        const val TOOLS = """
uniform vec3 uTools; // zebra from, clipping on, peaking above
vec3 tools(vec3 c, vec3 done, vec3 up, vec3 down, vec3 left, vec3 right) {
    float light = dot(c, WEIGHTS);
    float edge = length(vec2(dot(right - left, WEIGHTS), dot(up - down, WEIGHTS)));
    if (edge > uTools.z) done = vec3(1.0, 0.15, 0.1);
    if (light >= uTools.x) {
        float stripe = mod(gl_FragCoord.x + gl_FragCoord.y, 20.0);
        if (stripe < 8.0) done = vec3(0.08);
    }
    if (uTools.y > 0.5) {
        if (max(c.r, max(c.g, c.b)) >= 0.985) done = vec3(1.0, 0.1, 0.35);
        else if (max(c.r, max(c.g, c.b)) <= 0.02) done = vec3(0.1, 0.35, 1.0);
    }
    return done;
}
"""
    }
}

/** What to mark on the live view. These never reach a photo. */
data class LiveTools(val zebraFrom: Float? = null, val clipping: Boolean = false, val peakingAbove: Float? = null) {
    val any get() = zebraFrom != null || clipping || peakingAbove != null
}
