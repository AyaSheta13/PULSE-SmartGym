package com.ayasheta.pulsesmartgym.core.data.repository.calibration

import com.ayasheta.pulsesmartgym.core.data.local.database.dao.CalibrationDao
import com.ayasheta.pulsesmartgym.core.data.local.database.entity.CalibrationRecordEntity
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomCalibrationRepository(
    private val calibrationDao: CalibrationDao,
) : CalibrationRepository {

    override fun observeCalibration(
        ownerId: String,
        deviceId: String,
        exerciseId: String,
    ): Flow<ScopedCalibrationRecord?> =
        calibrationDao.observeLatest(ownerId, deviceId, exerciseId).map { it?.toDomain() }

    override suspend fun getCalibration(
        ownerId: String,
        deviceId: String,
        exerciseId: String,
    ): ScopedCalibrationRecord? =
        calibrationDao.getLatest(ownerId, deviceId, exerciseId)?.toDomain()

    override suspend fun saveValidCalibration(record: ScopedCalibrationRecord) {
        require(record.confidence > 0f) { "Refusing to persist zero-confidence calibration" }
        calibrationDao.upsert(record.toEntity())
    }

    override suspend fun invalidateForExercise(ownerId: String, deviceId: String, exerciseId: String) {
        calibrationDao.deleteForExercise(ownerId, deviceId, exerciseId)
    }

    override suspend fun invalidateForDevice(ownerId: String, deviceId: String) {
        calibrationDao.deleteForDevice(ownerId, deviceId)
    }

    override suspend fun invalidateIfIncompatible(
        ownerId: String,
        deviceId: String,
        exerciseId: String,
        firmwareSignature: String,
        profileId: String,
        profileVersion: Int,
        placement: SensorPlacement,
        mountingOrientation: MountingOrientation,
    ): Boolean {
        val existing = calibrationDao.getLatest(ownerId, deviceId, exerciseId)?.toDomain() ?: return false
        val compatible = existing.firmwareSignature == firmwareSignature &&
            existing.profileId == profileId &&
            existing.profileVersion == profileVersion &&
            existing.placement == placement &&
            existing.mountingOrientation == mountingOrientation
        if (!compatible) {
            calibrationDao.deleteForExercise(ownerId, deviceId, exerciseId)
            return true
        }
        return false
    }

    private fun CalibrationRecordEntity.toDomain(): ScopedCalibrationRecord? {
        if (ownerId.isBlank() || deviceId.isBlank() || exerciseId.isBlank() || profileVersion < 1) return null
        if (!confidence.isFinite() || confidence <= 0f || confidence > 1f) return null
        if (!gyroBiasXDps.isFinite() || !gyroBiasYDps.isFinite() || !gyroBiasZDps.isFinite()) return null
        if (!referenceRollDeg.isFinite() || !referencePitchDeg.isFinite()) return null
        val parsedPlacement = SensorPlacement.entries.firstOrNull { it.name == placement } ?: return null
        val parsedOrientation = MountingOrientation.entries.firstOrNull { it.name == mountingOrientation } ?: return null
        return ScopedCalibrationRecord(
            ownerId = ownerId,
            deviceId = deviceId,
            firmwareSignature = firmwareSignature,
            exerciseId = exerciseId,
            profileId = profileId,
            profileVersion = profileVersion,
            placement = parsedPlacement,
            mountingOrientation = parsedOrientation,
            gyroBiasXDps = gyroBiasXDps,
            gyroBiasYDps = gyroBiasYDps,
            gyroBiasZDps = gyroBiasZDps,
            referenceRollDeg = referenceRollDeg,
            referencePitchDeg = referencePitchDeg,
            confidence = confidence,
            calibrationRevision = calibrationRevision,
            calibratedAtEpochMs = calibratedAtEpochMs,
        )
    }

    private fun ScopedCalibrationRecord.toEntity(): CalibrationRecordEntity = CalibrationRecordEntity(
        id = "$ownerId::$deviceId::$exerciseId",
        ownerId = ownerId,
        deviceId = deviceId,
        firmwareSignature = firmwareSignature,
        exerciseId = exerciseId,
        profileId = profileId,
        profileVersion = profileVersion,
        placement = placement.name,
        mountingOrientation = mountingOrientation.name,
        gyroBiasXDps = gyroBiasXDps,
        gyroBiasYDps = gyroBiasYDps,
        gyroBiasZDps = gyroBiasZDps,
        referenceRollDeg = referenceRollDeg,
        referencePitchDeg = referencePitchDeg,
        confidence = confidence,
        calibrationRevision = calibrationRevision,
        calibratedAtEpochMs = calibratedAtEpochMs,
    )
}
