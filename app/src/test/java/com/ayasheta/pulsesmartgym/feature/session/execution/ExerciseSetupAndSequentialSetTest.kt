package com.ayasheta.pulsesmartgym.feature.session.execution

import androidx.lifecycle.SavedStateHandle
import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.SimulatedBleTransport
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionPipelineAdapter
import com.ayasheta.pulsesmartgym.core.model.common.DataError
import com.ayasheta.pulsesmartgym.core.model.common.DomainResult
import com.ayasheta.pulsesmartgym.core.model.common.RecordSetResult
import com.ayasheta.pulsesmartgym.core.model.common.WeightLoad
import com.ayasheta.pulsesmartgym.core.model.common.WeightUnit
import com.ayasheta.pulsesmartgym.core.model.device.DeviceConnectionState
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.TrackingMode
import com.ayasheta.pulsesmartgym.core.model.exercise.EquipmentCategory
import com.ayasheta.pulsesmartgym.core.model.exercise.MuscleGroup
import com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory
import com.ayasheta.pulsesmartgym.core.model.motion.MountingOrientation
import com.ayasheta.pulsesmartgym.core.model.motion.ScopedCalibrationRecord
import com.ayasheta.pulsesmartgym.core.model.motion.SensorPlacement
import com.ayasheta.pulsesmartgym.core.model.profile.AuthState
import com.ayasheta.pulsesmartgym.core.model.profile.AuthUser
import com.ayasheta.pulsesmartgym.core.model.profile.UserPreferences
import com.ayasheta.pulsesmartgym.core.model.repository.AuthRepository
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import com.ayasheta.pulsesmartgym.core.model.repository.UserPreferencesRepository
import com.ayasheta.pulsesmartgym.core.model.repository.WorkoutSessionRepository
import com.ayasheta.pulsesmartgym.core.model.session.PerformedSet
import com.ayasheta.pulsesmartgym.core.model.session.RecordSetRequest
import com.ayasheta.pulsesmartgym.core.model.session.SessionExercise
import com.ayasheta.pulsesmartgym.core.model.session.SessionPlannedSet
import com.ayasheta.pulsesmartgym.core.model.session.SessionRestState
import com.ayasheta.pulsesmartgym.core.model.session.SessionStatus
import com.ayasheta.pulsesmartgym.core.model.session.WorkoutSession
import com.ayasheta.pulsesmartgym.feature.session.counter.SetDraftStore
import com.ayasheta.pulsesmartgym.feature.session.dashboard.SessionUiMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ObsoleteCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class, ObsoleteCoroutinesApi::class)
class ExerciseSetupAndSequentialSetTest {

    private val viewModelStore = androidx.lifecycle.ViewModelStore()
    private var vmCounter = 0

    private fun <T : androidx.lifecycle.ViewModel> registerVm(factory: () -> T): T {
        val key = "vm_${vmCounter++}"
        val provider = androidx.lifecycle.ViewModelProvider(
            viewModelStore,
            object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <V : androidx.lifecycle.ViewModel> create(modelClass: Class<V>): V = factory() as V
            },
        )
        return provider[key, SetExecutionViewModel::class.java] as T
    }

    @Before
    fun setup() {
        Dispatchers.setMain(mainThread)
    }

    @After
    fun teardown() {
        viewModelStore.clear()
        runBlocking(mainThread) { delay(150) }
        Dispatchers.resetMain()
    }

    companion object {
        private val mainThread = newSingleThreadContext("ExerciseSetupTestMain")
    }

    @Test
    fun sequentialSetActivation_unlocksOneSetAtATime_andPreservesStateOnRestore() {
        val sessionInitial = WorkoutSession(
            id = "sess_seq",
            ownerProfileId = "u1",
            sourcePlanId = "plan_1",
            planNameSnapshot = "Upper",
            startedAtEpochMs = 1_000L,
            status = SessionStatus.ACTIVE,
            exercises = listOf(
                SessionExercise(
                    id = "se_1",
                    sessionId = "sess_seq",
                    sourceExerciseId = "ex_bicep_curl",
                    exerciseNameSnapshot = "Bicep Curl",
                    muscleGroupSnapshot = MuscleGroup.BICEPS,
                    equipmentSnapshot = EquipmentCategory.DUMBBELL,
                    trackingCategorySnapshot = TrackingCategory.ANGULAR,
                    orderIndex = 0,
                    plannedSets = listOf(
                        SessionPlannedSet("ps1", "se_1", 1, 10, WeightLoad.fromKilograms(12.0), 60),
                        SessionPlannedSet("ps2", "se_1", 2, 10, WeightLoad.fromKilograms(12.0), 60),
                        SessionPlannedSet("ps3", "se_1", 3, 10, WeightLoad.fromKilograms(12.0), 60),
                    ),
                    performedSets = emptyList(),
                ),
            ),
        )

        val initialUi = SessionUiMapper.mapToActiveUiState(sessionInitial, WeightUnit.KG, 5_000L)
        val initialSets = initialUi.exercises.first().sets
        assertFalse(initialSets[0].isLocked)
        assertTrue(initialSets[1].isLocked)
        assertTrue(initialSets[2].isLocked)

        val sessionAfterSet1 = sessionInitial.copy(
            exercises = listOf(
                sessionInitial.exercises.first().copy(
                    performedSets = listOf(
                        PerformedSet(
                            id = "perf_1",
                            sessionId = "sess_seq",
                            sessionExerciseId = "se_1",
                            setIndex = 1,
                            fullReps = 10,
                            partialReps = 0,
                            actualLoad = WeightLoad.fromKilograms(12.0),
                            completedAtEpochMs = 4_000L,
                            trackingMode = TrackingMode.DEVICE_ASSISTED,
                            origin = MeasurementOrigin.SIMULATED_TELEMETRY,
                        ),
                    ),
                ),
            ),
        )
        val afterSet1Ui = SessionUiMapper.mapToActiveUiState(sessionAfterSet1, WeightUnit.KG, 8_000L)
        val afterSet1Sets = afterSet1Ui.exercises.first().sets
        assertFalse(afterSet1Sets[0].isLocked)
        assertTrue(afterSet1Sets[0].performed != null)
        assertFalse(afterSet1Sets[1].isLocked)
        assertTrue(afterSet1Sets[2].isLocked)
    }

    @Test
    fun simulatedSet1_setupSheet_optionalTestRep_doesNotCountTowardStats_andSkipRunsBackgroundPrep() = runBlocking {
        val transport = SimulatedBleTransport(scanDelayMs = 10L, connectStepDelayMs = 10L)
        val simSource = RealBleDeviceDataSource(
            transport = transport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            allowZeroTokenCompatibility = false,
            providerType = DeviceProviderType.SIMULATED,
        )
        val deviceRepo = DefaultDeviceRepository(
            fakeDataSource = FakeDeviceDataSource(),
            realBleDataSource = RealBleDeviceDataSource(),
            simulatedBleTransport = transport,
            simulatedBleDataSource = simSource,
        ).apply { selectProvider(DeviceProviderType.SIMULATED) }

        deviceRepo.startScan()
        withTimeout(3_000) { deviceRepo.discoveredDevices.first { it.isNotEmpty() } }
        deviceRepo.connect(SimulatedBleTransport.SIM_DEVICE_ID)
        withTimeout(3_000) { deviceRepo.linkState.first { it.phase == DeviceConnectionState.CONNECTED } }

        val calRepo = InMemoryCalRepo()
        val coordinator = PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepo,
            calibrationRepository = calRepo,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepo),
            maxSampleStalenessMs = 30_000L,
        )
        val sessionRepo = InMemorySessionRepo("ex_bicep_curl")
        val draftStore = SetDraftStore()

        val vmSet1 = registerVm {
            SetExecutionViewModel(
                sessionId = "sess_1",
                exerciseId = "se_1",
                setIndex = 1,
                authRepository = FakeAuthRepo("u1"),
                workoutSessionRepository = sessionRepo,
                userPreferencesRepository = FakePrefsRepo(),
                deviceRepository = deviceRepo,
                fakeDeviceDataSource = null,
                setDraftStore = draftStore,
                savedStateHandle = SavedStateHandle(),
                executionEnvironment = ExecutionEnvironmentKind.DEMO,
                physicalMeasurementCoordinator = coordinator,
                calibrationRepository = calRepo,
                simulatedBleTransport = transport,
                elapsedRealtimeMs = { System.currentTimeMillis() },
            )
        }

        withTimeout(3_000) {
            vmSet1.uiState.first {
                it is SetExecutionUiState.Active && it.exerciseSetupSheet.visible
            }
        }
        val sheetInit = (vmSet1.uiState.value as SetExecutionUiState.Active).exerciseSetupSheet
        assertEquals(ExerciseSetupStage.INSTRUCTIONS, sheetInit.stage)
        assertTrue(sheetInit.isSimulated)

        // Optional Test Rep: prepares sensor automatically & detects 1 rep without adding to workout stats
        vmSet1.startExerciseSetupTestRep()
        withTimeout(5_000) {
            vmSet1.uiState.first {
                (it as? SetExecutionUiState.Active)?.exerciseSetupSheet?.stage == ExerciseSetupStage.TEST_REP_WAITING
            }
        }
        vmSet1.simulateExerciseSetupTestRep()
        withTimeout(5_000) {
            vmSet1.uiState.first {
                (it as? SetExecutionUiState.Active)?.exerciseSetupSheet?.stage == ExerciseSetupStage.TEST_REP_DETECTED
            }
        }

        vmSet1.startSetAfterExerciseSetupTest()
        withTimeout(3_000) {
            vmSet1.uiState.first {
                it is SetExecutionUiState.Active &&
                    it.phase == SetExecutionPhase.InProgress &&
                    !it.exerciseSetupSheet.visible
            }
        }
        val activeAfterTest = vmSet1.uiState.value as SetExecutionUiState.Active
        assertEquals(0, activeAfterTest.fullReps)
        assertEquals(0, activeAfterTest.partialReps)

        // Set 2 must NOT show the bottom sheet
        val vmSet2 = registerVm {
            SetExecutionViewModel(
                sessionId = "sess_1",
                exerciseId = "se_1",
                setIndex = 2,
                authRepository = FakeAuthRepo("u1"),
                workoutSessionRepository = sessionRepo,
                userPreferencesRepository = FakePrefsRepo(),
                deviceRepository = deviceRepo,
                fakeDeviceDataSource = null,
                setDraftStore = draftStore,
                savedStateHandle = SavedStateHandle(),
                executionEnvironment = ExecutionEnvironmentKind.DEMO,
                physicalMeasurementCoordinator = coordinator,
                calibrationRepository = calRepo,
                simulatedBleTransport = transport,
                elapsedRealtimeMs = { System.currentTimeMillis() },
            )
        }
        withTimeout(3_000) { vmSet2.uiState.first { it is SetExecutionUiState.Active } }
        delay(50L)
        assertFalse((vmSet2.uiState.value as SetExecutionUiState.Active).exerciseSetupSheet.visible)

        coordinator.activeContext.value?.windowId?.let {
            coordinator.cancelSetWindow(it)
        }
        transport.close()
    }

    private class FakeAuthRepo(ownerId: String) : AuthRepository {
        private val state = MutableStateFlow<AuthState>(
            AuthState.Authenticated(AuthUser(ownerId, "Tester", "u@test.com", true)),
        )
        override fun observeAuthState(): Flow<AuthState> = state
        override suspend fun restoreSession(): AuthState = state.value
        override suspend fun continueAsGuest() = throw UnsupportedOperationException()
        override suspend fun registerLocalAccount(fullName: String, email: String, password: String) = throw UnsupportedOperationException()
        override suspend fun signInWithEmail(email: String, password: String, rememberMe: Boolean) = throw UnsupportedOperationException()
        override suspend fun signOut() {}
        override suspend fun resetPassword(newPassword: String) = throw UnsupportedOperationException()
        override suspend fun signInDemo(displayName: String, email: String) = throw UnsupportedOperationException()
    }

    private class FakePrefsRepo : UserPreferencesRepository {
        private val prefs = MutableStateFlow(UserPreferences(preferredWeightUnit = WeightUnit.KG))
        override fun observePreferences(): Flow<UserPreferences> = prefs
        override suspend fun updatePreferredWeightUnit(unit: WeightUnit) {}
        override suspend fun updateDefaultRestSeconds(seconds: Int) {}
        override suspend fun setOnboardingCompleted(completed: Boolean) {}
        override suspend fun updateRepSoundEnabled(enabled: Boolean) { prefs.value = prefs.value.copy(repSoundEnabled = enabled) }
    }

    private class InMemoryCalRepo : CalibrationRepository {
        private val store = MutableStateFlow<Map<String, ScopedCalibrationRecord>>(emptyMap())
        private fun k(o: String, d: String, e: String) = "$o|$d|$e"
        override fun observeCalibration(ownerId: String, deviceId: String, exerciseId: String): Flow<ScopedCalibrationRecord?> =
            store.map { it[k(ownerId, deviceId, exerciseId)] }
        override suspend fun getCalibration(ownerId: String, deviceId: String, exerciseId: String): ScopedCalibrationRecord? =
            store.value[k(ownerId, deviceId, exerciseId)]
        override suspend fun saveValidCalibration(record: ScopedCalibrationRecord) {
            store.value = store.value + (k(record.ownerId, record.deviceId, record.exerciseId) to record)
        }
        override suspend fun invalidateForExercise(ownerId: String, deviceId: String, exerciseId: String) {
            store.value = store.value - k(ownerId, deviceId, exerciseId)
        }
        override suspend fun invalidateForDevice(ownerId: String, deviceId: String) {
            store.value = store.value.filterKeys { !it.startsWith("$ownerId|$deviceId|") }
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
        ): Boolean = false
    }

    private class InMemorySessionRepo(sourceExerciseId: String) : WorkoutSessionRepository {
        private val session = MutableStateFlow<WorkoutSession?>(
            WorkoutSession(
                id = "sess_1",
                ownerProfileId = "u1",
                sourcePlanId = "plan_1",
                planNameSnapshot = "Upper",
                startedAtEpochMs = 1_000L,
                status = SessionStatus.ACTIVE,
                exercises = listOf(
                    SessionExercise(
                        id = "se_1",
                        sessionId = "sess_1",
                        sourceExerciseId = sourceExerciseId,
                        exerciseNameSnapshot = "Bicep Curl",
                        muscleGroupSnapshot = MuscleGroup.BICEPS,
                        equipmentSnapshot = EquipmentCategory.DUMBBELL,
                        trackingCategorySnapshot = TrackingCategory.ANGULAR,
                        orderIndex = 0,
                        plannedSets = listOf(
                            SessionPlannedSet("ps1", "se_1", 1, 10, WeightLoad.fromKilograms(12.0), 60),
                            SessionPlannedSet("ps2", "se_1", 2, 10, WeightLoad.fromKilograms(12.0), 60),
                        ),
                        performedSets = emptyList(),
                    ),
                ),
            ),
        )
        override fun observeSession(ownerId: String, sessionId: String): Flow<WorkoutSession?> = session
        override fun observeActiveSession(ownerId: String): Flow<WorkoutSession?> = session
        override suspend fun getSession(ownerId: String, sessionId: String): WorkoutSession? = session.value
        override suspend fun startSessionFromPlan(ownerId: String, planId: String) = throw UnsupportedOperationException()
        override suspend fun startSessionFromHistory(ownerId: String, historicalSessionId: String) = throw UnsupportedOperationException()
        override suspend fun recordPerformedSet(ownerId: String, request: RecordSetRequest): RecordSetResult =
            RecordSetResult.InvalidState("unused")
        override suspend fun correctPerformedSet(ownerId: String, request: RecordSetRequest) =
            throw UnsupportedOperationException()
        override suspend fun completeSession(ownerId: String, sessionId: String) = DomainResult.Success(session.value!!)
        override suspend fun endSessionEarly(ownerId: String, sessionId: String) = DomainResult.Success(session.value!!)
        override fun observeRestState(ownerId: String, sessionId: String): Flow<SessionRestState?> = MutableStateFlow(null)
        override suspend fun startRestTimer(ownerId: String, sessionId: String, exerciseId: String, exerciseName: String, completedSetIndex: Int, durationSeconds: Int, nextExerciseId: String?, nextSetIndex: Int?) =
            DomainResult.Success(SessionRestState(sessionId, exerciseId, exerciseName, completedSetIndex, nextExerciseId, nextSetIndex, durationSeconds, 1000L))
        override suspend fun extendRestTimer(ownerId: String, sessionId: String, additionalSeconds: Int) =
            DomainResult.Failure(DataError.NotFound("None"))
        override suspend fun clearRestTimer(ownerId: String, sessionId: String) = DomainResult.Success(Unit)
    }
}
