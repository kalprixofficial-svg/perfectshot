package com.kalprix.perfectshot.processing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** How photos are put together. */
enum class Blend {
    /** Lined up and averaged, leaving out whatever moved: less grain. */
    ALIGNED,
    /** Averaged as they are: movement turns smooth. */
    SMOOTH,
    /** The brightest of all: moving lights draw lines. */
    TRAILS,
}

private fun read(file: File): Bitmap =
    BitmapFactory.decodeFile(file.path) ?: throw IOException("One of the photos could not be read")

/** A black and white copy at half size or less. */
fun greyCopy(photo: Bitmap, width: Int = photo.width / 2): Grey {
    val height = (photo.height.toLong() * width / photo.width).toInt().coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(photo, width, height, true)
    val pixels = IntArray(width * height)
    small.getPixels(pixels, 0, width, 0, 0, width, height)
    if (small !== photo) small.recycle()
    return Grey.from(pixels, width, height)
}

/** Merges several photos into one on the graphics chip. */
object PhotoStack {
    /** Merges [others] into [photo], then brightens it as [wish] says. [photo] is changed in place at the very end. */
    fun merge(photo: Bitmap, others: List<File>, wish: ToneWish?) {
        val began = System.nanoTime()
        val grey = greyCopy(photo)
        val aligner = Aligner(grey)
        val stacker = Stacker(photo.width, photo.height, Blend.ALIGNED)
        try {
            stacker.begin(photo)
            for (file in others) {
                val frame = read(file)
                if (frame.width == photo.width && frame.height == photo.height) {
                    stacker.add(frame, aligner.find(greyCopy(frame)))
                }
                frame.recycle()
            }
            var small = grey
            while (small.width > 320) small = small.half()
            stacker.finish(photo, wish?.let { planTone(small, it) })
        } finally {
            stacker.close()
        }
        Log.i("PerfectShot", "Merged ${others.size + 1} photos of ${photo.width} x ${photo.height} in ${(System.nanoTime() - began) / 1_000_000} ms")
    }

    /** The file whose photo shows the most fine detail, which means the least shake. */
    fun sharpest(files: List<File>): File = files.maxBy { file ->
        val small = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 2 })
        if (small == null) -1.0 else greyCopy(small, small.width / 2).detail().also { small.recycle() }
    }
}

/** Builds one long exposure from photos as they arrive, on a thread of its own. */
class LongStack(private val trails: Boolean) {
    private val thread = Executors.newSingleThreadExecutor()
    private val queue = AtomicInteger()
    private var stacker: Stacker? = null
    private var size: Pair<Int, Int>? = null
    private var failed: Throwable? = null

    /** Photos not yet added. Taking more than it can add would fill the memory. */
    val waiting: Int get() = queue.get()

    fun add(file: File, keep: Boolean) {
        queue.incrementAndGet()
        thread.execute {
            try {
                if (failed == null) {
                    val frame = read(file)
                    val stack = stacker ?: Stacker(frame.width, frame.height, if (trails) Blend.TRAILS else Blend.SMOOTH).also {
                        stacker = it
                        size = frame.width to frame.height
                    }
                    if (size == frame.width to frame.height) stack.add(frame, null)
                    frame.recycle()
                }
            } catch (e: Exception) {
                failed = e
            } catch (e: OutOfMemoryError) {
                failed = e
            } finally {
                if (!keep) file.delete()
                queue.decrementAndGet()
            }
        }
    }

    /** Writes the result over [photo]. */
    fun finish(photo: Bitmap) {
        try {
            thread.submit(
                Callable {
                    failed?.let { throw it }
                    val stack = stacker ?: throw IOException("No photos to merge")
                    if (size != photo.width to photo.height) throw IOException("The photos differ in size")
                    stack.finish(photo, null)
                },
            ).get()
        } catch (e: ExecutionException) {
            throw IOException("The long exposure failed", e.cause)
        }
    }

    fun close() {
        thread.execute { stacker?.close() }
        thread.shutdown()
    }
}

/** Adds photos up in high precision. Use it only on the thread that made it. */
internal class Stacker(private val width: Int, private val height: Int, private val blend: Blend) {
    private val gl = Gl(version = 3)
    private var total = 0
    private var target = 0
    private var base = 0
    private var frame = 0
    private var count = 0
    private val merging: Int

    init {
        try {
            val limit = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, limit, 0)
            if (width > limit[0] || height > limit[0]) throw GlProblem("The photo is too large for the graphics chip")
            total = Gl.texture(GLES20.GL_TEXTURE_2D)
            GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, GLES30.GL_RGBA16F, width, height)
            val made = IntArray(1)
            GLES20.glGenFramebuffers(1, made, 0)
            target = made[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, total, 0)
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                throw GlProblem("The graphics chip can't add up photos")
            }
            GLES20.glClearColor(0f, 0f, 0f, 0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            merging = Gl.program(NET, MERGE)
            Gl.check("Preparing to merge")
        } catch (e: Exception) {
            gl.close()
            throw e
        }
    }

    fun close() = gl.close()

    /** The photo that all others are lined up with. */
    fun begin(photo: Bitmap) {
        base = upload(photo, 0)
        put(base, Shifts.none(), trusted = true)
    }

    fun add(photo: Bitmap, shifts: Shifts?) {
        frame = upload(photo, frame)
        put(frame, shifts ?: Shifts.none(), trusted = blend != Blend.ALIGNED)
    }

    private fun upload(photo: Bitmap, into: Int): Int {
        val levels = if (blend == Blend.ALIGNED) 3 else 1
        val id = if (into != 0) into else Gl.texture(GLES20.GL_TEXTURE_2D).also {
            GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, levels, GLES30.GL_RGBA8, width, height)
            if (levels > 1) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_NEAREST)
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, photo)
        if (levels > 1) GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        Gl.check("Loading a photo")
        return id
    }

    private fun put(photo: Int, shifts: Shifts, trusted: Boolean) {
        count++
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(merging)
        fun at(name: String) = GLES20.glGetUniformLocation(merging, name)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, photo)
        GLES20.glUniform1i(at("uFrame"), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (trusted) photo else base)
        GLES20.glUniform1i(at("uBase"), 1)
        GLES20.glUniform1f(at("uNoise"), shifts.noise.coerceIn(0f, 0.06f))
        GLES20.glUniform1f(at("uTrusted"), if (trusted) 1f else 0f)
        GLES20.glUniform1f(at("uLinear"), if (blend == Blend.ALIGNED) 0f else 1f)

        GLES20.glEnable(GLES20.GL_BLEND)
        when (blend) {
            Blend.ALIGNED -> GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
            // A running average keeps its precision however many photos there are.
            Blend.SMOOTH -> {
                GLES20.glBlendColor(0f, 0f, 0f, 1f / count)
                GLES20.glBlendFunc(GLES20.GL_CONSTANT_ALPHA, GLES20.GL_ONE_MINUS_CONSTANT_ALPHA)
            }
            Blend.TRAILS -> {
                GLES20.glBlendEquation(GLES30.GL_MAX)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
            }
        }
        val net = net(shifts)
        val place = GLES20.glGetAttribLocation(merging, "aPlace")
        val shift = GLES20.glGetAttribLocation(merging, "aShift")
        GLES20.glEnableVertexAttribArray(place)
        GLES20.glEnableVertexAttribArray(shift)
        net.position(0)
        GLES20.glVertexAttribPointer(place, 2, GLES20.GL_FLOAT, false, 16, net)
        net.position(2)
        GLES20.glVertexAttribPointer(shift, 2, GLES20.GL_FLOAT, false, 16, net)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, shifts.columns * shifts.rows * 6)
        GLES20.glDisableVertexAttribArray(place)
        GLES20.glDisableVertexAttribArray(shift)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glBlendEquation(GLES20.GL_FUNC_ADD)
        GLES20.glFinish()
        Gl.check("Merging a photo")
    }

    /** Two triangles for each gap in the net; the graphics chip bends smoothly in between. */
    private fun net(s: Shifts): FloatBuffer {
        val points = ByteBuffer.allocateDirect(s.columns * s.rows * 6 * 16).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fun node(column: Int, row: Int) {
            val i = row * (s.columns + 1) + column
            points.put(column / s.columns.toFloat()).put(row / s.rows.toFloat()).put(s.x[i]).put(s.y[i])
        }
        for (row in 0 until s.rows) for (column in 0 until s.columns) {
            node(column, row); node(column + 1, row); node(column, row + 1)
            node(column + 1, row); node(column + 1, row + 1); node(column, row + 1)
        }
        return points
    }

    /** Draws the finished photo over [photo], a strip at a time to save memory. */
    fun finish(photo: Bitmap, tone: TonePlan?) {
        val program = Gl.program(FLAT, FINISH)
        val rows = minOf(1024, height)
        val strip = Gl.texture(GLES20.GL_TEXTURE_2D)
        GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, rows)
        val made = IntArray(1)
        GLES20.glGenFramebuffers(1, made, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, made[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, strip, 0)

        GLES20.glUseProgram(program)
        fun at(name: String) = GLES20.glGetUniformLocation(program, name)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, total)
        GLES20.glUniform1i(at("uTotal"), 0)
        GLES20.glUniform1i(at("uMap"), 1)
        GLES20.glUniform1f(at("uLinear"), if (blend == Blend.ALIGNED) 0f else 1f)
        GLES20.glUniform1f(at("uTone"), if (tone == null) 0f else 1f)
        GLES20.glUniform2f(at("uDot"), 1f / width, 1f / height)
        if (tone != null) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            Gl.texture(GLES20.GL_TEXTURE_2D)
            val numbers = ByteBuffer.allocateDirect(tone.map.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            numbers.put(tone.map).position(0)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RG16F, tone.width, tone.height, 0, GLES30.GL_RG, GLES20.GL_FLOAT, numbers,
            )
            GLES20.glUniform1f(at("uStops"), tone.stops)
            GLES20.glUniform1f(at("uTop"), tone.top)
        }
        val corner = GLES20.glGetAttribLocation(program, "aCorner")
        GLES20.glEnableVertexAttribArray(corner)
        GLES20.glVertexAttribPointer(corner, 2, GLES20.GL_FLOAT, false, 0, Gl.CORNERS)
        val pixels = ByteBuffer.allocateDirect(width * rows * 4)
        val canvas = Canvas(photo)
        var top = 0
        while (top < height) {
            val part = minOf(rows, height - top)
            GLES20.glViewport(0, -top, width, height)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            pixels.rewind()
            GLES20.glReadPixels(0, 0, width, part, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
            Gl.check("Finishing the photo")
            pixels.rewind()
            val piece = Bitmap.createBitmap(width, part, Bitmap.Config.ARGB_8888)
            piece.copyPixelsFromBuffer(pixels)
            canvas.drawBitmap(piece, 0f, top.toFloat(), null)
            piece.recycle()
            top += part
        }
        GLES20.glDisableVertexAttribArray(corner)
    }

    private companion object {
        const val NET = """#version 300 es
in vec2 aPlace;
in vec2 aShift;
out vec2 vAt;
out vec2 vFrom;
void main() {
    vAt = aPlace;
    vFrom = aPlace + aShift;
    gl_Position = vec4(aPlace * 2.0 - 1.0, 0.0, 1.0);
}
"""

        /**
         * Compares small, calm copies of the two photos. Where they differ by more than the noise
         * explains, something moved there, and the photo is left out of that spot.
         */
        const val MERGE = """#version 300 es
precision highp float;
in vec2 vAt;
in vec2 vFrom;
uniform sampler2D uFrame;
uniform sampler2D uBase;
uniform float uNoise;
uniform float uTrusted;
uniform float uLinear;
out vec4 result;
float apart(float level) {
    vec3 d = abs(textureLod(uFrame, vFrom, level).rgb - textureLod(uBase, vAt, level).rgb);
    return max(d.r, max(d.g, d.b));
}
void main() {
    vec3 c = textureLod(uFrame, vFrom, 0.0).rgb;
    float weight = 1.0;
    if (uTrusted < 0.5) {
        float fine = uNoise * 3.0 + 0.012;
        float broad = uNoise * 1.8 + 0.010;
        weight = (1.0 - smoothstep(fine, fine * 2.0, apart(1.0))) * (1.0 - smoothstep(broad, broad * 2.0, apart(2.0)));
        vec2 inside = step(vec2(0.0), vFrom) * step(vFrom, vec2(1.0));
        weight *= inside.x * inside.y;
    }
    if (uLinear > 0.5) c = pow(c, vec3(2.2));
    result = vec4(c * weight, weight);
}
"""

        const val FLAT = """#version 300 es
in vec2 aCorner;
out vec2 vAt;
void main() {
    gl_Position = vec4(aCorner, 0.0, 1.0);
    vAt = aCorner * 0.5 + 0.5;
}
"""

        const val FINISH = """#version 300 es
precision highp float;
in vec2 vAt;
uniform sampler2D uTotal;
uniform sampler2D uMap;
uniform float uLinear;
uniform float uTone;
uniform float uStops;
uniform float uTop;
uniform vec2 uDot;
out vec4 result;
const vec3 WEIGHTS = vec3(0.2126, 0.7152, 0.0722);
vec3 merged(vec2 at) {
    vec4 s = texture(uTotal, at);
    return s.rgb / max(s.a, 0.001);
}
float curve(float x) {
    if (x < -4.0) x += 0.4 * min(1.0, (-4.0 - x) / 3.0);
    if (x <= -1.5 || uTop <= 0.02) return x;
    float u = x + 1.5;
    float from = uTop + 1.5;
    float to = 1.47;
    return -1.5 + u / (1.0 + (from - to) / (from * to) * u);
}
void main() {
    vec3 c = merged(vAt);
    if (uTone > 0.5) {
        // Brightening shows coloured specks in the dark, so colour there is averaged with its neighbours.
        float light = dot(c, WEIGHTS);
        float dark = 1.0 - smoothstep(0.1, 0.4, light);
        if (dark > 0.0) {
            vec3 sum = c - light;
            float weight = 1.0;
            for (int i = 0; i < 8; i++) {
                float angle = float(i) * 0.7854;
                vec3 n = merged(vAt + vec2(cos(angle), sin(angle)) * uDot * (i % 2 == 0 ? 2.0 : 4.0));
                float l = dot(n, WEIGHTS);
                float w = 1.0 - smoothstep(0.03, 0.12, abs(l - light));
                sum += (n - l) * w;
                weight += w;
            }
            c = max(mix(c, light + sum / weight, dark), 0.0);
        }
        vec3 linear = pow(c, vec3(2.2));
        float x = log2(dot(linear, WEIGHTS) + 0.0001) + uStops;
        vec2 map = texture(uMap, vAt).rg;
        float broad = map.x * x + map.y;
        float wanted = curve(broad) + (x - broad) * 1.06;
        linear *= exp2(wanted - x + uStops);
        float most = max(linear.r, max(linear.g, linear.b));
        if (most > 1.0) linear = mix(linear / most, vec3(1.0), min(1.0, (most - 1.0) * 0.6));
        c = pow(linear, vec3(1.0 / 2.2));
    } else if (uLinear > 0.5) {
        c = pow(c, vec3(1.0 / 2.2));
    }
    result = vec4(c, 1.0);
}
"""
    }
}
