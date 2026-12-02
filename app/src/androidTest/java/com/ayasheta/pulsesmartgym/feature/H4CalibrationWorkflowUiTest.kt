package com.ayasheta.pulsesmartgym.feature

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.SimulatedBleTransport
import com.ayasheta.pulsesmartgym.core.data.di.PulseDataContainer
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionPipelineAdapter
import com.ayasheta.pulsesmartgym.core.designsystem.theme.PulseTheme
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import com.ayasheta.pulsesmartgym.core.model.common.WeightLoad
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.workout.PlanExerciseDraft
import com.ayasheta.pulsesmartgym.core.model.workout.PlannedSetDraft
import com.ayasheta.pulsesmartgym.core.model.workout.WorkoutPlanDraft
import com.ayasheta.pulsesmartgym.feature.session.counter.SetDraftStore
import com.ayasheta.pulsesmartgym.feature.session.execution.ExerciseSetupStage
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionPhase
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionScreen
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionUiState
import com.ayasheta.pulsesmartgym.feature.session.execution.SetExecutionViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class H4CalibrationWorkflowUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun exerciseSetupBottomSheet_showsPlacementIllustration_andRunsOptionalTestRep() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val isolated = PulseDataContainer.createIsolatedForTesting(context)
        val base = isolated.container
        val simTransport = SimulatedBleTransport(scanDelayMs = 10L, connectStepDelayMs = 10L)
        try {
            val simSource = RealBleDeviceDataSource(
                transport = simTransport,
                initialConfig = BleProtocolConfig.pulseImuV1Config(),
                providerType = DeviceProviderType.SIMULATED,
            )
            val deviceRepo = DefaultDeviceRepository(
                fakeDataSource = FakeDeviceDataSource(),
                realBleDataSource = RealBleDeviceDataSource(),
                simulatedBleTransport = simTransport,
                simulatedBleDataSource = simSource,
            ).apply { selectProvider(DeviceProviderType.SIMULATED) }

            val coordinator = PhysicalMeasurementCoordinator(
                deviceRepository = deviceRepo,
                calibrationRepository = base.calibrationRepository,
                pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
            )

            lateinit var sessionId: String
            lateinit var exerciseId: String
            runBlocking {
                base.exerciseRepository.observeAll().first { it.isNotEmpty() }
                val guest = (base.authRepository.continueAsGuest() as DomainResult.Success).data
                val plan = (
                    base.workoutPlanRepository.createPlan(
                        ownerId = guest.id,
                        draft = WorkoutPlanDraft(
                            name = "Setup Sheet E2E",
                            exercises = listOf(
                                PlanExerciseDraft(
                                    exerciseId = "ex_bicep_curl",
                                    orderIndex = 0,
                                    plannedSets = listOf(
                                        PlannedSetDraft(
                                            setIndex = 1,
                                            targetReps = 10,
                                            targetLoad = WeightLoad.fromKilograms(12.0),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ) as DomainResult.Success
                    ).data
                val created = (base.workoutSessionRepository.startSessionFromPlan(guest.id, plan.id) as DomainResult.Success).data
                sessionId = created.id
                exerciseId = created.exercises.first().id

                deviceRepo.startScan()
                deviceRepo.discoveredDevices.first { it.isNotEmpty() }
                deviceRepo.connect(SimulatedBleTransport.SIM_DEVICE_ID)
                deviceRepo.linkState.first { it.phase == DeviceConnectionState.CONNECTED }
            }

            val vm = SetExecutionViewModel(
                sessionId = sessionId,
                exerciseId = exerciseId,
                setIndex = 1,
                authRepository = base.authRepository,
                workoutSessionRepository = base.workoutSessionRepository,
                userPreferencesRepository = base.userPreferencesRepository,
                deviceRepository = deviceRepo,
                fakeDeviceDataSource = null,
                setDraftStore = SetDraftStore(),
                savedStateHandle = SavedStateHandle(),
                executionEnvironment = ExecutionEnvironmentKind.DEMO,
                physicalMeasurementCoordinator = coordinator,
                calibrationRepository = base.calibrationRepository,
                simulatedBleTransport = simTransport,
            )

            composeRule.setContent {
                PulseTheme {
                    SetExecutionScreen(
                        viewModel = vm,
                        onBackClick = {},
                        onSetFinished = { _, _, _, _ -> },
                        onSessionCompleted = {},
                        onSessionEndedEarly = {},
                    )
                }
            }

            composeRule.waitUntil(5_000) {
                (vm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.visible == true
            }

            composeRule.onNodeWithTag("exercise_setup_sheet").assertIsDisplayed()
            composeRule.onNodeWithTag("exercise_placement_illustration", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithText("Starting Posture", substring = true, useUnmergedTree = true).assertIsDisplayed()

            composeRule.onNodeWithTag("button_setup_test_rep").performScrollTo().performClick()
            composeRule.waitUntil(6_000) {
                (vm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.stage ==
                    ExerciseSetupStage.TEST_REP_WAITING
            }

            composeRule.onNodeWithTag("button_sim_test_rep").performScrollTo().performClick()
            composeRule.waitUntil(6_000) {
                (vm.uiState.value as? SetExecutionUiState.Active)?.exerciseSetupSheet?.stage ==
                    ExerciseSetupStage.TEST_REP_DETECTED
            }

            composeRule.onNodeWithTag("button_setup_start_set").performScrollTo().performClick()
            composeRule.waitUntil(5_000) {
                val active = vm.uiState.value as? SetExecutionUiState.Active
                active?.phase == SetExecutionPhase.InProgress && !active.exerciseSetupSheet.visible
            }

            val finalState = vm.uiState.value as SetExecutionUiState.Active
            assertEquals(0, finalState.fullReps)
            assertEquals(0, finalState.partialReps)

            runBlocking {
                coordinator.activeContext.value?.windowId?.let { coordinator.cancelSetWindow(it) }
            }
        } finally {
            simTransport.close()
            isolated.close()
        }
    }
}
