package com.mchong.webwrapper

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build

/**
 * Reads the real hinge angle (0 = closed, 180 = fully flat) from the phone's hinge sensor.
 * Foldable phones usually have one (Android 11+). [onAngle] gets degrees, or is never called when the
 * device has no such sensor ([available] is false).
 */
class HingeAngle(context: Context, private val onAngle: (Float) -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? =
        if (Build.VERSION.SDK_INT >= 30) manager.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) else null

    val available get() = sensor != null

    fun start() {
        sensor?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    fun stop() = manager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        last = event.values[0]
        onAngle(event.values[0])
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        /** Latest angle seen by any instance, or null if none yet. */
        @Volatile var last: Float? = null
    }
}
