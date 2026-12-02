package com.ayasheta.pulsesmartgym.feature

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayasheta.pulsesmartgym.MainActivity
import com.ayasheta.pulsesmartgym.PulseApplication
import com.ayasheta.pulsesmartgym.core.data.di.PulseDataContainer
import com.ayasheta.pulsesmartgym.core.designsystem.component.generic.PulseTab
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import com.ayasheta.pulsesmartgym.core.model.common.WeightUnit
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.profile.AuthState
import com.ayasheta.pulsesmartgym.core.model.profile.ExperienceLevel
import com.ayasheta.pulsesmartgym.core.model.profile.FitnessGoal
import com.ayasheta.pulsesmartgym.core.model.profile.FitnessGoalsDraft
import com.ayasheta.pulsesmartgym.core.model.profile.GenderIdentity
import com.ayasheta.pulsesmartgym.core.model.profile.PersonalInfoDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SimulatedDeviceFullJourneyUiTest {

    private val isolatedRule = SimJourneyIsolatedContainerRule()
    private val activityRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(isolatedRule).around(activityRule)

    @Test
    fun simulatedBle_fullJourney_scanConnect_3StepCalibrate_realEngineReps_dropReconnect_finishAndIsolateHistory() {
        val genuineContainer = isolatedRule.container
        val ownerId = runBlocking {
            (genuineContainer.authRepository.restoreSession() as AuthState.Authenticated).user.id
        }

        // 1. Open My Device -> Search & Connect -> Connect PULSE-001 (Simulated BLE)
        activityRule.waitUntil(15_000) {
            runCatching { activityRule.onNodeWithText("THIS WEEK'S PROGRESS").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("home_bluetooth_chip").performClick()
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithTag("button_search_connect_device").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_search_connect_device").performScrollTo().performClick()
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithTag("button_connect_sim_pulse_001").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_connect_sim_pulse_001").performClick()

        val gotConnectedCard = runCatching {
            activityRule.waitUntil(5_000) {
                runCatching { activityRule.onNodeWithTag("connected_success_card").assertExists(); true }.getOrDefault(false)
            }
            true
        }.getOrDefault(false)
        val screenHint = listOf(
            "Device Connected",
            "Connecting",
            "Available Devices",
            "Searching for Devices",
            "My Device",
            "THIS WEEK'S PROGRESS",
        ).firstOrNull { label ->
            runCatching { activityRule.onNodeWithText(label, substring = true).assertExists(); true }.getOrDefault(false)
        } ?: "unknown"
        assertTrue(
            "connected_success_card missing! screenHint=$screenHint | link=${genuineContainer.deviceRepository.linkState.value}",
            gotConnectedCard,
        )
        activityRule.onNodeWithTag("button_view_in_device_center").performScrollTo().performClick()
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithTag("my_device_connected_card").assertExists(); true }.getOrDefault(false)
        }
        assertEquals(DeviceProviderType.SIMULATED, genuineContainer.deviceRepository.linkState.value.providerType)
        activityRule.onNodeWithTag("button_open_calibration_workflow").performScrollTo().assertIsDisplayed()

        // 2. Start Demo Workout -> Open active set -> Calibrate Sensor via 3-step CalibrationWorkflowScreen
        activityRule.onNodeWithTag("button_start_workout_auto_tracking").performScrollTo().performClick()
        activityRule.waitUntil(10_000) {
            runCatching { activityRule.onNodeWithTag("session_progress_card").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onAllNodesWithText("Start").onFirst().performScrollTo().performClick()
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithTag("button_set_calibrate_imu").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_set_calibrate_imu").performClick()

        // Step 1: Attach Sensor -> Hold Still
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithTag("button_cal_proceed_hold_still").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_cal_proceed_hold_still").performScrollTo().performClick()

        // Step 2 -> Step 3: Hold Still auto-calibrates via SimulatedBleTransport -> Motion Check
        activityRule.waitUntil(8_000) {
            runCatching { activityRule.onNodeWithTag("button_sim_motion_check_rep").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_sim_motion_check_rep").performScrollTo().performClick()

        // Step 3 complete -> Start Workout
        activityRule.waitUntil(8_000) {
            runCatching { activityRule.onNodeWithTag("button_cal_start_workout").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_cal_start_workout").performScrollTo().performClick()

        // 3. Back on SetExecutionScreen (now calibrated) -> Start Set -> Real engine reps -> Drop BLE -> Reconnect -> Finish Set
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithText("Start Set").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_set_execution_primary").performClick()
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithText("Finish Set").assertExists(); true }.getOrDefault(false)
        }

        activityRule.onNodeWithTag("button_sim_full_rep").performScrollTo().performClick()
        activityRule.waitUntil(6_000) {
            runCatching { activityRule.onAllNodesWithText("1").onFirst().assertExists(); true }.getOrDefault(false)
        }

        activityRule.onNodeWithTag("button_sim_partial_rep").performScrollTo().performClick()
        activityRule.waitUntil(6_000) {
            runCatching { activityRule.onAllNodesWithText("2").onFirst().assertExists(); true }.getOrDefault(false)
        }

        // Simulate connection loss -> recovery sheet -> Reconnect Device
        activityRule.onNodeWithTag("button_sim_drop_ble").performScrollTo().performClick()
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithTag("connection_lost_recovery_overlay").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_recovery_reconnect").performClick()
        activityRule.waitUntil(8_000) {
            runCatching { activityRule.onNodeWithTag("connection_lost_recovery_overlay").assertDoesNotExist(); true }.getOrDefault(false)
        }

        // Finish Set (after reconnect finishes) -> End Workout Early -> Summary -> Home
        activityRule.waitUntil(8_000) {
            runCatching {
                activityRule.onNodeWithText("Connected (Sim)").assertExists()
                activityRule.onNodeWithTag("button_set_execution_primary").assertExists()
                true
            }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_set_execution_primary").performClick()

        activityRule.waitUntil(10_000) {
            runCatching { activityRule.onNodeWithText("Skip Rest").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithText("Skip Rest").performClick()
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithTag("button_end_workout").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_end_workout").performClick()
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithTag("button_confirm_end_workout").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("button_confirm_end_workout").performClick()
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithTag("summary_headline").assertExists(); true }.getOrDefault(false)
        }
        activityRule.onNodeWithTag("result_performance_summary").performScrollTo().assertIsDisplayed()
        activityRule.onNodeWithTag("button_summary_back_home").performScrollTo().performClick()

        // 4. Genuine History remains 100% isolated from simulated workouts
        activityRule.waitUntil(5_000) {
            runCatching { activityRule.onNodeWithText(PulseTab.HISTORY.label).assertExists(); true }.getOrDefault(false)
        }
        val genuineHistory = runBlocking { genuineContainer.workoutHistoryRepository.observeHistory(ownerId).first() }
        assertTrue(genuineHistory.isEmpty())
        activityRule.onNodeWithText(PulseTab.HISTORY.label).performClick()
        activityRule.onNodeWithText("No Workouts Recorded Yet").assertIsDisplayed()
    }
}

private class SimJourneyIsolatedContainerRule : ExternalResource() {
    lateinit var container: PulseDataContainer
        private set
    private var isolated: PulseDataContainer.IsolatedTestContainer? = null

    override fun before() {
        val app = ApplicationProvider.getApplicationContext<PulseApplication>()
        val created = PulseDataContainer.createIsolatedForTesting(app)
        isolated = created
        container = created.container
        app.setTestDataContainerOverride(created.container)
        runBlocking {
            val user = (created.container.authRepository.continueAsGuest() as DomainResult.Success).data
            created.container.userProfileRepository.saveCompletedProfile(
                ownerId = user.id,
                personalInfo = PersonalInfoDraft("Aya Sheta", GenderIdentity.FEMALE, 25, 168, 62.0, WeightUnit.KG),
                goals = FitnessGoalsDraft(FitnessGoal.STRENGTH, ExperienceLevel.INTERMEDIATE, 4),
            )
            created.container.userPreferencesRepository.setOnboardingCompleted(true)
        }
    }

    override fun after() {
        val app = ApplicationProvider.getApplicationContext<PulseApplication>()
        app.setTestDataContainerOverride(null)
        isolated?.close()
        isolated = null
    }
}
