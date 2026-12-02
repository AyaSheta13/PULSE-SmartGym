package com.ayasheta.pulsesmartgym.navigation.route

import androidx.navigation3.runtime.NavKey
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import kotlinx.serialization.Serializable

@Serializable
data object MyDevice : NavKey

@Serializable
data object DeviceDiscovery : NavKey

@Serializable
data object HardwareDiagnostics : NavKey

@Serializable
data class CalibrationWorkflow(
    val initialExerciseId: String? = null,
    val returnToActiveSet: Boolean = false,
    val environment: ExecutionEnvironmentKind = ExecutionEnvironmentKind.GENUINE,
) : NavKey

@Serializable
data object EditProfile : NavKey
