package com.ayasheta.pulsesmartgym.core.model.repository

import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import kotlinx.coroutines.flow.Flow

interface CalibrationRepository {
    fun observeCalibration(ownerId: String, deviceId: String, exerciseId: String): Flow<ScopedCalibrationRecord?>
    suspend fun getCalibration(ownerId: String, deviceId: String, exerciseId: String): ScopedCalibrationRecord?
    suspend fun saveValidCalibration(record: ScopedCalibrationRecord)
    suspend fun invalidateForExercise(ownerId: String, deviceId: String, exerciseId: String)
    suspend fun invalidateForDevice(ownerId: String, deviceId: String)
    suspend fun invalidateIfIncompatible(
        ownerId: String,
        deviceId: String,
        exerciseId: String,
        firmwareSignature: String,
        profileId: String,
        profileVersion: Int,
        placement: SensorPlacement,
        mountingOrientation: MountingOrientation,
    ): Boolean
}
