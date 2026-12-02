package com.ayasheta.pulsesmartgym.feature.workout.exercise

import androidx.annotation.DrawableRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayasheta.pulsesmartgym.core.model.exercise.MuscleGroup
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.repository.ExerciseRepository
import com.ayasheta.pulsesmartgym.feature.workout.components.displayLabel
import com.ayasheta.pulsesmartgym.feature.workout.components.resolveExerciseAnimationFrames
import com.ayasheta.pulsesmartgym.feature.workout.components.resolveExerciseDetailIllustrationRes
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class ExerciseSensorSetupUiModel(
    val placement: SensorPlacement?,
    val placementLabel: String,
    val mountingOrientation: String,
    val startingPosture: String,
    val connectionGuidance: String,
    val isAutoTrackable: Boolean,
)

sealed interface ExerciseDetailsUiState {
    data object Loading : ExerciseDetailsUiState
    data class NotFound(val exerciseId: String) : ExerciseDetailsUiState
    data class Loaded(
        val exerciseId: String,
        val name: String,
        val bodyPartLabel: String,
        val equipmentLabel: String,
        val categoryLabel: String,
        @param:DrawableRes val imageRes: Int,
        val guide: ExerciseGuide,
        val sensorSetup: ExerciseSensorSetupUiModel,
        val animationFrames: List<Int> = listOf(imageRes),
    ) : ExerciseDetailsUiState
}

fun resolveExerciseSensorSetup(
    exerciseId: String,
    muscleGroup: MuscleGroup,
): ExerciseSensorSetupUiModel {
    val entry = PhysicalImuExerciseCatalog.findEntry(exerciseId)
    val profile = entry?.profile
    val placementInstr = entry?.placementInstruction
    val placement = profile?.placement ?: when (muscleGroup) {
        MuscleGroup.LEGS -> SensorPlacement.THIGH
        MuscleGroup.BACK, MuscleGroup.CHEST -> SensorPlacement.UPPER_ARM
        MuscleGroup.SHOULDERS -> SensorPlacement.UPPER_ARM
        MuscleGroup.BICEPS, MuscleGroup.TRICEPS -> SensorPlacement.FOREARM
        MuscleGroup.CORE, MuscleGroup.FULL_BODY -> SensorPlacement.UPPER_BACK
    }
    val placementLabel = when (placement) {
        SensorPlacement.FOREARM -> "Outer forearm (near wrist)"
        SensorPlacement.UPPER_ARM -> "Outer upper arm (mid-bicep/tricep)"
        SensorPlacement.THIGH -> "Front/outer thigh (mid-quad)"
        SensorPlacement.UPPER_BACK -> "Upper back / torso strap"
        SensorPlacement.SHANK -> "Lower leg / shin strap"
    }
    val isAutoTrackable = profile?.isRepetitivelyTrackable == true
    val connectionGuidance = if (isAutoTrackable) {
        "Connect your PULSE sensor in My Device before starting the workout. Keep the strap snug so the sensor stays aligned throughout every repetition."
    } else {
        "Connect your PULSE sensor in My Device before starting if available, or log this exercise manually during your set."
    }
    return ExerciseSensorSetupUiModel(
        placement = placement,
        placementLabel = placementLabel,
        mountingOrientation = placementInstr?.mountingOrientationDesc
            ?: "Secure the strap flat against the target limb with the sensor housing facing outward and snug enough not to slip.",
        startingPosture = placementInstr?.startingPosture
            ?: "Adopt the controlled starting posture for this movement and pause briefly before beginning your first rep.",
        connectionGuidance = connectionGuidance,
        isAutoTrackable = isAutoTrackable,
    )
}

class ExerciseDetailsViewModel(
    private val exerciseId: String,
    exerciseRepository: ExerciseRepository,
) : ViewModel() {

    val uiState: StateFlow<ExerciseDetailsUiState> = exerciseRepository.observeAll()
        .map { exercises ->
            val match = exercises.firstOrNull { it.id == exerciseId }
            if (match == null) {
                ExerciseDetailsUiState.NotFound(exerciseId)
            } else {
                ExerciseDetailsUiState.Loaded(
                    exerciseId = match.id,
                    name = match.name,
                    bodyPartLabel = match.muscleGroup.displayLabel(),
                    equipmentLabel = match.equipment.displayLabel(),
                    categoryLabel = match.trackingCategory.displayLabel(),
                    imageRes = resolveExerciseDetailIllustrationRes(match.imageKey, match.muscleGroup),
                    guide = ExerciseGuideCatalog.forExercise(match),
                    sensorSetup = resolveExerciseSensorSetup(match.id, match.muscleGroup),
                    animationFrames = resolveExerciseAnimationFrames(match.imageKey, match.muscleGroup),
                )
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = ExerciseDetailsUiState.Loading,
        )
}
