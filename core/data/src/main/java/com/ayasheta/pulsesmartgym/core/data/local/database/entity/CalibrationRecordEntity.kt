package com.ayasheta.pulsesmartgym.core.data.local.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "scoped_calibrations")
data class CalibrationRecordEntity(
    @PrimaryKey
    val id: String,
    val ownerId: String,
    val deviceId: String,
    val firmwareSignature: String,
    val exerciseId: String,
    val profileId: String,
    val profileVersion: Int,
    val placement: String,
    val mountingOrientation: String,
    val gyroBiasXDps: Float,
    val gyroBiasYDps: Float,
    val gyroBiasZDps: Float,
    val referenceRollDeg: Float,
    val referencePitchDeg: Float,
    val confidence: Float,
    val calibrationRevision: Long,
    val calibratedAtEpochMs: Long,
)
