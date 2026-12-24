package com.kalprix.perfectshot.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** Reports how far the phone is from level. Only runs while asked to, to save battery. */
class LevelSensor(context: Context, private val onTilt: (Float?) -> Unit) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var on = false
    private var smooth: FloatArray? = null

    fun watch(wanted: Boolean) {
        if (wanted == on || sensor == null) return
        on = wanted
        smooth = null
        if (wanted) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI) else sensors.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val last = smooth ?: event.values.copyOf(3).also { smooth = it }
        for (i in 0..2) last[i] += (event.values[i] - last[i]) * 0.3f
        onTilt(tiltDegrees(last[0], last[1], last[2]))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
