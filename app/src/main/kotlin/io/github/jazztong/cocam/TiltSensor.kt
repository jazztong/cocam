package io.github.jazztong.cocam

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import io.github.jazztong.cocam.coach.Tilt

/** How the phone is held, relative to the ground. */
class TiltSensor(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    @Volatile
    private var gravity = floatArrayOf(0f, 0f, 0f)

    fun start() {
        sensor?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = manager.unregisterListener(this)

    fun read(displayRotation: Int): Tilt {
        val (x, y, z) = gravity
        return Tilt.fromGravity(x, y, z, displayRotation) ?: Tilt(0f, 0f)
    }

    /** How the phone itself is held, even when the screen does not turn with it. */
    fun quarterTurns(current: Int): Int {
        val (x, y, z) = gravity
        return Tilt.quarterTurns(x, y, z, current)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val old = gravity
        gravity = FloatArray(3) { old[it] + (event.values[it] - old[it]) * 0.3f }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
