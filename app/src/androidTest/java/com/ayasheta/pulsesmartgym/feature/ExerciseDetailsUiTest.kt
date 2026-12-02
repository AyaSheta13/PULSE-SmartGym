package com.ayasheta.pulsesmartgym.feature

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.ayasheta.pulsesmartgym.R
import com.ayasheta.pulsesmartgym.core.data.local.database.ExerciseCatalogSeed
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.exercise.ExerciseDefinition
import com.ayasheta.pulsesmartgym.core.model.exercise.MuscleGroup
import com.ayasheta.pulsesmartgym.feature.workout.components.displayLabel
import com.ayasheta.pulsesmartgym.feature.workout.components.resolveExerciseThumbnailRes
import com.ayasheta.pulsesmartgym.feature.workout.exercise.ExerciseDetailsScreenContent
import com.ayasheta.pulsesmartgym.feature.workout.exercise.ExerciseDetailsUiState
import com.ayasheta.pulsesmartgym.feature.workout.exercise.ExerciseGuideCatalog
import com.ayasheta.pulsesmartgym.feature.workout.picker.ExercisePickerItemUiModel
import com.ayasheta.pulsesmartgym.feature.workout.picker.ExercisePickerScreenContent
import com.ayasheta.pulsesmartgym.feature.workout.picker.ExercisePickerUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ExerciseDetailsUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun exerciseDetailsScreen_displaysPhoto_category_bodyPart_andInstructions() {
        val benchEntity = ExerciseCatalogSeed.defaultExercises.first()
        val bench = ExerciseDefinition(
            id = benchEntity.id,
            name = benchEntity.name,
            muscleGroup = benchEntity.muscleGroup,
            equipment = benchEntity.equipment,
            trackingCategory = benchEntity.trackingCategory,
            description = benchEntity.description,
            imageKey = benchEntity.imageKey,
        )
        val guide = ExerciseGuideCatalog.forExercise(bench)

        composeRule.setContent {
            PulseTheme {
                ExerciseDetailsScreenContent(
                    uiState = ExerciseDetailsUiState.Loaded(
                        exerciseId = bench.id,
                        name = bench.name,
                        bodyPartLabel = bench.muscleGroup.displayLabel(),
                        equipmentLabel = bench.equipment.displayLabel(),
                        categoryLabel = bench.trackingCategory.displayLabel(),
                        imageRes = com.ayasheta.pulsesmartgym.feature.workout.components.resolveExerciseDetailIllustrationRes(
                            bench.imageKey,
                            bench.muscleGroup,
                        ),
                        guide = guide,
                        sensorSetup = com.ayasheta.pulsesmartgym.feature.workout.exercise.resolveExerciseSensorSetup(
                            bench.id,
                            bench.muscleGroup,
                        ),
                    ),
                    onBackClick = {},
                )
            }
        }

        composeRule.onNodeWithTag("exercise_details_image").assertIsDisplayed()
        composeRule.onNodeWithText("Barbell Bench Press").assertIsDisplayed()
        composeRule.onNodeWithText("CHEST").assertIsDisplayed()
        composeRule.onNodeWithText("BARBELL").assertIsDisplayed()
        composeRule.onNodeWithText("LINEAR").assertIsDisplayed()
        composeRule.onNodeWithTag("exercise_details_primary_muscles").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_exercise_how_to").performClick()
        composeRule.onNodeWithTag("exercise_details_instructions").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_exercise_sensor_setup").performClick()
        composeRule.onNodeWithTag("exercise_details_sensor_setup").assertIsDisplayed()
    }

    @Test
    fun exerciseDetails_playsRealAnimatedWebpLoop_forMultipleExercises() {
        val sampleIds = listOf("ex_bicep_curl", "ex_bench_press", "ex_lat_pulldown")
        val allExercises = ExerciseCatalogSeed.defaultExercises
        var currentId by mutableStateOf(sampleIds.first())

        composeRule.setContent {
            val entity = allExercises.first { it.id == currentId }
            val def = ExerciseDefinition(
                id = entity.id,
                name = entity.name,
                muscleGroup = entity.muscleGroup,
                equipment = entity.equipment,
                trackingCategory = entity.trackingCategory,
                description = entity.description,
                imageKey = entity.imageKey,
            )
            PulseTheme {
                ExerciseDetailsScreenContent(
                    uiState = ExerciseDetailsUiState.Loaded(
                        exerciseId = def.id,
                        name = def.name,
                        bodyPartLabel = def.muscleGroup.displayLabel(),
                        equipmentLabel = def.equipment.displayLabel(),
                        categoryLabel = def.trackingCategory.displayLabel(),
                        imageRes = com.ayasheta.pulsesmartgym.feature.workout.components.resolveExerciseDetailIllustrationRes(
                            def.imageKey,
                            def.muscleGroup,
                        ),
                        guide = ExerciseGuideCatalog.forExercise(def),
                        sensorSetup = com.ayasheta.pulsesmartgym.feature.workout.exercise.resolveExerciseSensorSetup(
                            def.id,
                            def.muscleGroup,
                        ),
                    ),
                    onBackClick = {},
                )
            }
        }

        for (id in sampleIds) {
            composeRule.runOnUiThread { currentId = id }
            composeRule.waitForIdle()
            val entity = allExercises.first { it.id == id }
            composeRule.onNodeWithTag("exercise_details_image").assertIsDisplayed()
            val rootView = composeRule.activity.window.decorView
            val imageViews = ArrayList<android.view.View>()
            rootView.findViewsWithText(
                imageViews,
                "${entity.name} demonstration",
                android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION,
            )
            val iv = imageViews.filterIsInstance<android.widget.ImageView>().firstOrNull()
            assert(iv != null) { "ImageView not found for $id" }
            val anim = iv!!.drawable as? android.graphics.drawable.AnimatedImageDrawable
            assert(anim != null) { "Expected AnimatedImageDrawable for $id, got ${iv.drawable}" }
            assert(anim!!.isRunning) { "AnimatedImageDrawable is not running for $id" }
            assert(anim.repeatCount == android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE) {
                "Expected infinite repeat for $id"
            }
            val bmp1 = android.graphics.Bitmap.createBitmap(
                iv.width.coerceAtLeast(10),
                iv.height.coerceAtLeast(10),
                android.graphics.Bitmap.Config.ARGB_8888,
            )
            composeRule.runOnUiThread { iv.draw(android.graphics.Canvas(bmp1)) }
            Thread.sleep(450L)
            val bmp2 = android.graphics.Bitmap.createBitmap(
                iv.width.coerceAtLeast(10),
                iv.height.coerceAtLeast(10),
                android.graphics.Bitmap.Config.ARGB_8888,
            )
            composeRule.runOnUiThread { iv.draw(android.graphics.Canvas(bmp2)) }
            assert(!bmp1.sameAs(bmp2)) { "Frames did not advance for $id; animation appears frozen!" }
        }
    }

    @Test
    fun exercisePicker_infoButton_triggersDetailsWithoutTogglingSelection() {
        var toggledId: String? = null
        var detailsId: String? = null

        composeRule.setContent {
            PulseTheme {
                ExercisePickerScreenContent(
                    uiState = ExercisePickerUiState(
                        isLoading = false,
                        exercises = listOf(
                            ExercisePickerItemUiModel(
                                id = "ex_bench_press",
                                name = "Barbell Bench Press",
                                muscleGroup = MuscleGroup.CHEST,
                                muscleSubtitle = "Chest",
                                equipmentLabel = "Barbell",
                                thumbnailRes = R.drawable.ex_thumb_bench_press,
                                isSelected = false,
                            ),
                        ),
                    ),
                    onQueryChanged = {},
                    onFilterSelected = {},
                    onToggleExercise = { toggledId = it },
                    onBackClick = {},
                    onConfirmClick = {},
                    onExerciseDetailsClick = { detailsId = it },
                )
            }
        }

        composeRule.onNodeWithTag("picker_details_ex_bench_press").performClick()
        assertEquals("ex_bench_press", detailsId)
        assertEquals(null, toggledId)
        composeRule.onNodeWithTag("picker_toggle_ex_bench_press").performClick()
        assertEquals("ex_bench_press", toggledId)
    }
}
