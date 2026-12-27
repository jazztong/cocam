package io.github.jazztong.cocam

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock

/** Tells how much less the app should do, because the phone is warm or saves its battery. */
class PhoneHeat(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private var readMs = 0L

    /** 1 is as usual, 2 is half as often. */
    var ease = 1f
        private set

    /** Cheap to call often. */
    fun read(): Float {
        val now = SystemClock.elapsedRealtime()
        if (readMs != 0L && now - readMs < AGAIN_MS) return ease
        readMs = now
        val heat = power.currentThermalStatus
        val warm = when (heat) {
            PowerManager.THERMAL_STATUS_NONE -> 1f
            PowerManager.THERMAL_STATUS_LIGHT -> 1.5f
            PowerManager.THERMAL_STATUS_MODERATE -> 2.5f
            else -> 4f
        }
        ease = if (power.isPowerSaveMode) maxOf(warm, 1.5f) else warm
        DebugLog.noteChange("Heat", "status $heat, saves battery ${power.isPowerSaveMode}, looks every ${(200 * ease).toInt()} ms at most")
        return ease
    }

    private companion object {
        const val AGAIN_MS = 5000L
    }
}
