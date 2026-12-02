package com.ayasheta.pulsesmartgym.core.data.di

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import com.ayasheta.pulsesmartgym.core.data.audio.RepSoundPlayer
import com.ayasheta.pulsesmartgym.core.data.audio.SoundPoolRepSoundPlayer
import com.ayasheta.pulsesmartgym.core.data.device.DefaultDeviceRepository
import com.ayasheta.pulsesmartgym.core.data.device.FakeDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.RealBleDeviceDataSource
import com.ayasheta.pulsesmartgym.core.data.device.ble.AndroidBleTransport
import com.ayasheta.pulsesmartgym.core.data.device.ble.BleProtocolConfig
import com.ayasheta.pulsesmartgym.core.data.device.ble.PulseCaptureWriter
import com.ayasheta.pulsesmartgym.core.data.device.ble.SimulatedBleTransport
import com.ayasheta.pulsesmartgym.core.model.device.DeviceProviderType
import com.ayasheta.pulsesmartgym.core.data.motion.PhysicalMeasurementCoordinator
import com.ayasheta.pulsesmartgym.core.data.motion.PulseMotionPipelineAdapter
import com.ayasheta.pulsesmartgym.core.data.local.database.PulseDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import com.ayasheta.pulsesmartgym.core.data.local.database.PulseTransactionRunner
import com.ayasheta.pulsesmartgym.core.data.local.database.RoomTransactionRunner
import com.ayasheta.pulsesmartgym.core.data.local.preferences.PulsePreferencesDataSource
import com.ayasheta.pulsesmartgym.core.data.local.preferences.pulsePreferencesDataStore
import com.ayasheta.pulsesmartgym.core.data.repository.auth.LocalAuthRepository
import com.ayasheta.pulsesmartgym.core.data.repository.calibration.RoomCalibrationRepository
import com.ayasheta.pulsesmartgym.core.data.repository.exercise.RoomExerciseRepository
import com.ayasheta.pulsesmartgym.core.data.repository.history.RoomWorkoutHistoryRepository
import com.ayasheta.pulsesmartgym.core.data.repository.profile.DataStoreUserPreferencesRepository
import com.ayasheta.pulsesmartgym.core.data.repository.profile.RoomUserProfileRepository
import com.ayasheta.pulsesmartgym.core.data.repository.session.RoomWorkoutSessionRepository
import com.ayasheta.pulsesmartgym.core.data.repository.workout.RoomWorkoutPlanRepository
import com.ayasheta.pulsesmartgym.core.model.repository.AuthRepository
import com.ayasheta.pulsesmartgym.core.model.repository.CalibrationRepository
import com.ayasheta.pulsesmartgym.core.model.device.DeviceRepository
import com.ayasheta.pulsesmartgym.core.model.repository.ExerciseRepository
import com.ayasheta.pulsesmartgym.core.model.repository.UserPreferencesRepository
import com.ayasheta.pulsesmartgym.core.model.repository.UserProfileRepository
import com.ayasheta.pulsesmartgym.core.model.repository.WorkoutHistoryRepository
import com.ayasheta.pulsesmartgym.core.model.repository.WorkoutPlanRepository
import com.ayasheta.pulsesmartgym.core.model.repository.WorkoutSessionRepository

open class PulseDataContainer(
    context: Context,
    private val customDatabase: PulseDatabase? = null,
    private val customPreferencesDataSource: PulsePreferencesDataSource? = null,
    private val seedDefaultPlansOnFirstUse: Boolean = true,
) {
    private val appContext = context.applicationContext
    private val isDebuggable = (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    val database: PulseDatabase by lazy {
        customDatabase ?: Room.databaseBuilder(
            appContext,
            PulseDatabase::class.java,
            "pulse_smart_gym.db",
        ).addMigrations(
            PulseDatabase.MIGRATION_1_2,
            PulseDatabase.MIGRATION_2_3,
            PulseDatabase.MIGRATION_3_4,
            PulseDatabase.MIGRATION_4_5,
            PulseDatabase.MIGRATION_5_6,
            PulseDatabase.MIGRATION_6_7,
            PulseDatabase.MIGRATION_7_8,
            PulseDatabase.MIGRATION_8_9,
        ).build()
    }

    private val transactionRunner: PulseTransactionRunner by lazy {
        RoomTransactionRunner(database)
    }

    private val preferencesDataSource: PulsePreferencesDataSource by lazy {
        customPreferencesDataSource ?: PulsePreferencesDataSource(appContext.pulsePreferencesDataStore)
    }

    val exerciseRepository: ExerciseRepository by lazy {
        RoomExerciseRepository(database.exerciseDao())
    }

    val workoutPlanRepository: WorkoutPlanRepository by lazy {
        RoomWorkoutPlanRepository(
            workoutPlanDao = database.workoutPlanDao(),
            exerciseDao = database.exerciseDao(),
            transactionRunner = transactionRunner,
            preferencesDataSource = preferencesDataSource,
            seedDefaultPlansOnFirstUse = seedDefaultPlansOnFirstUse,
            ownerSeedStateDao = database.ownerSeedStateDao(),
        )
    }

    val workoutSessionRepository: WorkoutSessionRepository by lazy {
        RoomWorkoutSessionRepository(
            sessionDao = database.workoutSessionDao(),
            planDao = database.workoutPlanDao(),
            exerciseDao = database.exerciseDao(),
            transactionRunner = transactionRunner,
        )
    }

    val workoutHistoryRepository: WorkoutHistoryRepository by lazy {
        RoomWorkoutHistoryRepository(database.workoutSessionDao())
    }

    val userPreferencesRepository: UserPreferencesRepository by lazy {
        DataStoreUserPreferencesRepository(preferencesDataSource)
    }

    open val userProfileRepository: UserProfileRepository by lazy {
        RoomUserProfileRepository(
            userProfileDao = database.userProfileDao(),
            transactionRunner = transactionRunner,
        )
    }

    val isDeveloperModeAvailable: Boolean
        get() = isDebuggable

    open val fakeDeviceDataSource: FakeDeviceDataSource by lazy {
        FakeDeviceDataSource()
    }

    open val simulatedBleTransport: SimulatedBleTransport by lazy {
        SimulatedBleTransport()
    }

    open val simulatedBleDeviceDataSource: RealBleDeviceDataSource by lazy {
        RealBleDeviceDataSource(
            transport = simulatedBleTransport,
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            allowZeroTokenCompatibility = false,
            providerType = DeviceProviderType.SIMULATED,
        )
    }

    open val realBleDeviceDataSource: RealBleDeviceDataSource by lazy {
        RealBleDeviceDataSource(
            transport = AndroidBleTransport(appContext),
            initialConfig = BleProtocolConfig.pulseImuV1Config(),
            captureWriter = if (isDebuggable) PulseCaptureWriter(File(appContext.filesDir, "ble_captures")) else null,
            allowZeroTokenCompatibility = false,
        )
    }

    open val deviceRepository: DeviceRepository by lazy {
        DefaultDeviceRepository(
            fakeDataSource = fakeDeviceDataSource,
            realBleDataSource = realBleDeviceDataSource,
            simulatedBleTransport = if (isDebuggable) simulatedBleTransport else null,
            simulatedBleDataSource = if (isDebuggable) simulatedBleDeviceDataSource else null,
            allowSimulatedProvider = isDebuggable,
        )
    }

    open val authRepository: AuthRepository by lazy {
        LocalAuthRepository(
            accountDao = database.localAccountDao(),
            preferencesDataSource = preferencesDataSource,
            transactionRunner = transactionRunner,
            allowDemoSignIn = isDebuggable,
        )
    }

    open val calibrationRepository: CalibrationRepository by lazy {
        RoomCalibrationRepository(database.calibrationDao())
    }

    open val exerciseNoteRepository: com.ayasheta.pulsesmartgym.core.model.history.ExerciseNoteRepository by lazy {
        com.ayasheta.pulsesmartgym.core.data.repository.history.RoomExerciseNoteRepository(
            database.exerciseNoteDao(),
        )
    }

    open val physicalMeasurementCoordinator: PhysicalMeasurementCoordinator by lazy {
        PhysicalMeasurementCoordinator(
            deviceRepository = deviceRepository,
            calibrationRepository = calibrationRepository,
            pipelineAdapter = PulseMotionPipelineAdapter(deviceRepository = deviceRepository),
            requireRuntimePlacementConfirmation = true,
        )
    }

    val repSoundPlayer: RepSoundPlayer by lazy {
        SoundPoolRepSoundPlayer(
            appContext = appContext,
            userPreferencesRepository = userPreferencesRepository,
        )
    }

    class IsolatedTestContainer(
        val container: PulseDataContainer,
        private val closeAction: () -> Unit,
    ) : AutoCloseable {
        override fun close() {
            closeAction()
        }
    }

    companion object {
        fun createIsolatedForTesting(
            context: Context,
            seedDefaultPlansOnFirstUse: Boolean = false,
        ): IsolatedTestContainer {
            val appContext = context.applicationContext
            val tempDir = File(appContext.cacheDir, "pulse_isolated_test_${System.nanoTime()}").apply {
                mkdirs()
            }
            val isolatedDb = Room.inMemoryDatabaseBuilder(appContext, PulseDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val isolatedDataStore = PreferenceDataStoreFactory.create(
                scope = dataStoreScope,
                produceFile = { File(tempDir, "isolated_prefs.preferences_pb") },
            )
            val container = PulseDataContainer(
                context = appContext,
                customDatabase = isolatedDb,
                customPreferencesDataSource = PulsePreferencesDataSource(isolatedDataStore),
                seedDefaultPlansOnFirstUse = seedDefaultPlansOnFirstUse,
            )
            return IsolatedTestContainer(container) {
                isolatedDb.close()
                dataStoreScope.cancel()
                tempDir.deleteRecursively()
            }
        }
    }
}
