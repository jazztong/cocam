package io.github.jazztong.cocam

import android.content.Context
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import kotlin.math.hypot

private const val DEFAULT_LENS_MM = 23f
private const val FULL_FRAME_DIAGONAL_MM = 43.27f

/** The main lens as a 35 mm equivalent, which is what 1x zoom means. */
fun mainLensMm(context: Context): Float {
    val manager = context.getSystemService(CameraManager::class.java)
    return try {
        manager.cameraIdList.map(manager::getCameraCharacteristics)
            .firstOrNull { it[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK }
            ?.let(::equivalentMm)
            // Some phones report nonsense here; every main phone lens falls in this range.
            ?.takeIf { it in 18f..35f }
            ?: DEFAULT_LENS_MM
    } catch (_: CameraAccessException) {
        DEFAULT_LENS_MM
    }
}

private fun equivalentMm(camera: CameraCharacteristics): Float? {
    val focal = camera[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull() ?: return null
    val sensor = camera[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE] ?: return null
    return focal * FULL_FRAME_DIAGONAL_MM / hypot(sensor.width, sensor.height)
}
