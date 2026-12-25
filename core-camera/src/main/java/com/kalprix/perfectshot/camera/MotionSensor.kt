package com.kalprix.perfectshot.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import com.kalprix.perfectshot.processing.MotionLog
import com.kalprix.perfectshot.processing.Turn
import kotlin.math.max
import kotlin.math.sqrt

/** Follows how the phone turns, about 200 times a second. Only runs while asked to, to save battery. */
class MotionSensor(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val thread by lazy { HandlerThread("motion").apply { start() } }
    private var on = false
    val log = MotionLog()

    val works: Boolean get() = sensor != null

    fun watch(wanted: Boolean) {
        if (wanted == on || sensor == null) return
        on = wanted
        log.clear()
        if (wanted) sensors.registerListener(this, sensor, 5000, Handler(thread.looper)) else sensors.unregisterListener(this)
    }

    /** How fast the phone is turning, in degrees a second. */
    fun speed(): Double = (log.spread(60_000_000L) ?: 0.0) / 0.06

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        val x = v[0].toDouble()
        val y = v[1].toDouble()
        val z = v[2].toDouble()
        val w = if (v.size > 3) v[3].toDouble() else sqrt(max(0.0, 1 - x * x - y * y - z * z))
        log.add(event.timestamp, Turn(w, x, y, z).unit())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
