package com.ayasheta.pulsesmartgym.feature.session.counter

import com.ayasheta.pulsesmartgym.core.model.common.WeightLoad
import com.ayasheta.pulsesmartgym.core.model.device.ExecutionEnvironmentKind
import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.device.RepMeasurement
import com.ayasheta.pulsesmartgym.core.model.device.TrackingMode
import java.util.concurrent.ConcurrentHashMap

data class SetExecutionDraft(
    val ownerId: String,
    val environment: ExecutionEnvironmentKind = ExecutionEnvironmentKind.GENUINE,
    val sessionId: String,
    val exerciseId: String,
    val setIndex: Int,
    val trackingWindowId: String = "${sessionId}_${exerciseId}_${setIndex}",
    val fullReps: Int,
    val partialReps: Int,
    val repRecords: List<RepMeasurement>,
    val acceptedEventIds: Set<String> = emptySet(),
    val origin: MeasurementOrigin = MeasurementOrigin.MANUAL_INPUT,
    val actualLoad: WeightLoad?,
    val hasInitializedLoad: Boolean = true,
    val setStartedAtElapsedMs: Long,
    val trackingMode: TrackingMode = if (repRecords.isNotEmpty()) TrackingMode.DEVICE_ASSISTED else TrackingMode.MANUAL,
    val hadDeviceTracking: Boolean,
    val isManualFallback: Boolean = false,
    val revision: Long = 0L,
    val unresolvedFinalizationLoss: Boolean = false,
    val unresolvedLossReason: String? = null,
    val confirmedIncompleteSave: Boolean = false,
    val finalizedProfileId: String? = null,
    val finalizedProfileVersion: Int? = null,
    val finalizedCalibrationRevision: Long? = null,
)

class SetDraftStore {
    private val drafts = ConcurrentHashMap<String, SetExecutionDraft>()
    private val setupHandledKeys = ConcurrentHashMap.newKeySet<String>()

    private fun setupKey(
        ownerId: String,
        environment: ExecutionEnvironmentKind,
        sessionId: String,
        exerciseId: String,
    ): String = "$ownerId::${environment.name}::$sessionId::$exerciseId"

    fun isExerciseSetupHandled(
        ownerId: String,
        environment: ExecutionEnvironmentKind,
        sessionId: String,
        exerciseId: String,
    ): Boolean = setupHandledKeys.contains(setupKey(ownerId, environment, sessionId, exerciseId))

    fun markExerciseSetupHandled(
        ownerId: String,
        environment: ExecutionEnvironmentKind,
        sessionId: String,
        exerciseId: String,
    ) {
        setupHandledKeys.add(setupKey(ownerId, environment, sessionId, exerciseId))
    }

    private fun key(
        ownerId: String,
        environment: ExecutionEnvironmentKind,
        sessionId: String,
        exerciseId: String,
        setIndex: Int,
    ): String = "$ownerId::${environment.name}::$sessionId::$exerciseId::$setIndex"

    fun put(draft: SetExecutionDraft) {
        drafts[key(draft.ownerId, draft.environment, draft.sessionId, draft.exerciseId, draft.setIndex)] = draft
    }

    fun peek(
        ownerId: String,
        environment: ExecutionEnvironmentKind,
        sessionId: String,
        exerciseId: String,
        setIndex: Int,
    ): SetExecutionDraft? = drafts[key(ownerId, environment, sessionId, exerciseId, setIndex)]

    fun consume(
        ownerId: String,
        environment: ExecutionEnvironmentKind,
        sessionId: String,
        exerciseId: String,
        setIndex: Int,
    ): SetExecutionDraft? = drafts.remove(key(ownerId, environment, sessionId, exerciseId, setIndex))

    fun clearForEnvironment(environment: ExecutionEnvironmentKind) {
        drafts.entries.removeIf { it.value.environment == environment }
        setupHandledKeys.removeIf { it.contains("::${environment.name}::") }
    }

    fun clearForOtherOwners(activeOwnerId: String?) {
        if (activeOwnerId == null) {
            drafts.clear()
            setupHandledKeys.clear()
        } else {
            drafts.entries.removeIf { it.value.ownerId != activeOwnerId }
            setupHandledKeys.removeIf { !it.startsWith("$activeOwnerId::") }
        }
    }

    fun clearAll() {
        drafts.clear()
        setupHandledKeys.clear()
    }
}

object SetDraftSavedStateCodec {
    const val MAX_SAVED_LEDGER_RECORDS = 100
    const val MAX_SAVED_EVENT_IDS = 120
    private const val VERSION_V1 = "v1"
    private const val VERSION_V2 = "v2"
    private const val VERSION_V3 = "v3"

    private fun enc(s: String): String =
        s.replace("%", "%25").replace("|", "%7C").replace(";", "%3B").replace(",", "%2C")

    private fun dec(s: String): String =
        s.replace("%2C", ",").replace("%3B", ";").replace("%7C", "|").replace("%25", "%")

    fun encode(draft: SetExecutionDraft): String {
        require(draft.repRecords.size <= MAX_SAVED_LEDGER_RECORDS) {
            "Repetition ledger size (${draft.repRecords.size}) exceeds limit ($MAX_SAVED_LEDGER_RECORDS)"
        }
        require(draft.acceptedEventIds.size <= MAX_SAVED_EVENT_IDS) {
            "Accepted event ID count (${draft.acceptedEventIds.size}) exceeds limit ($MAX_SAVED_EVENT_IDS)"
        }
        val repsEncoded = draft.repRecords.joinToString(";") { r ->
            listOf(
                r.repIndex.toString(),
                r.classification.name,
                r.totalDurationMs?.toString().orEmpty(),
                r.concentricDurationMs?.toString().orEmpty(),
                r.eccentricDurationMs?.toString().orEmpty(),
                r.angularRomDegrees?.toString().orEmpty(),
                r.linearRomCm?.toString().orEmpty(),
                r.origin.name,
                r.peakAccelerationMetersPerSecondSquared?.toString().orEmpty(),
                r.eventId?.let(::enc).orEmpty(),
                r.trackingWindowId?.let(::enc).orEmpty(),
                r.connectionGeneration?.toString().orEmpty(),
                r.streamEpoch?.toString().orEmpty(),
                r.profileId?.let(::enc).orEmpty(),
                r.profileVersion?.toString().orEmpty(),
                r.calibrationRevision?.toString().orEmpty(),
                r.recordedAtEpochMs?.toString().orEmpty(),
                r.metricDefinition?.let(::enc).orEmpty(),
            ).joinToString(",")
        }
        val eventsEncoded = draft.acceptedEventIds.joinToString(";") { enc(it) }
        return listOf(
            VERSION_V3,
            enc(draft.ownerId),
            draft.environment.name,
            enc(draft.sessionId),
            enc(draft.exerciseId),
            draft.setIndex.toString(),
            enc(draft.trackingWindowId),
            draft.fullReps.coerceAtLeast(0).toString(),
            draft.partialReps.coerceAtLeast(0).toString(),
            draft.origin.name,
            draft.actualLoad?.grams?.toString().orEmpty(),
            draft.hasInitializedLoad.toString(),
            draft.setStartedAtElapsedMs.toString(),
            draft.trackingMode.name,
            draft.hadDeviceTracking.toString(),
            draft.isManualFallback.toString(),
            repsEncoded,
            eventsEncoded,
            draft.revision.coerceAtLeast(0L).toString(),
            draft.unresolvedFinalizationLoss.toString(),
            draft.unresolvedLossReason?.let(::enc).orEmpty(),
            draft.confirmedIncompleteSave.toString(),
            draft.finalizedProfileId?.let(::enc).orEmpty(),
            draft.finalizedProfileVersion?.toString().orEmpty(),
            draft.finalizedCalibrationRevision?.toString().orEmpty(),
        ).joinToString("|")
    }

    fun decodeAndValidate(
        raw: String?,
        expectedOwnerId: String,
        expectedEnvironment: ExecutionEnvironmentKind,
        expectedSessionId: String,
        expectedExerciseId: String,
        expectedSetIndex: Int,
        currentElapsedMs: Long,
    ): SetExecutionDraft? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split("|")
        val version = parts.firstOrNull() ?: return null
        val isV1 = version == VERSION_V1 && parts.size == 18
        val isV2 = version == VERSION_V2 && parts.size == 19
        val isV3 = version == VERSION_V3 && parts.size == 25
        val hasExtendedRepFields = isV2 || isV3
        if (!isV1 && !isV2 && !isV3) return null
        val ownerId = dec(parts[1])
        if (ownerId != expectedOwnerId) return null
        val env = runCatching { ExecutionEnvironmentKind.valueOf(parts[2]) }.getOrNull() ?: return null
        if (env != expectedEnvironment) return null
        val sessionId = dec(parts[3])
        val exerciseId = dec(parts[4])
        val setIndex = parts[5].toIntOrNull() ?: return null
        if (sessionId != expectedSessionId || exerciseId != expectedExerciseId || setIndex != expectedSetIndex) {
            return null
        }
        val windowId = dec(parts[6])
        if (windowId.isBlank()) return null
        val fullReps = parts[7].toIntOrNull() ?: return null
        val partialReps = parts[8].toIntOrNull() ?: return null
        if (fullReps < 0 || partialReps < 0) return null
        val revision = if (hasExtendedRepFields) {
            parts[18].toLongOrNull()?.takeIf { it >= 0L } ?: return null
        } else {
            0L
        }
        val unresolvedFinalizationLoss = if (isV3) {
            parts[19].toBooleanStrictOrNull() ?: return null
        } else {
            false
        }
        val unresolvedLossReason = if (isV3 && parts[20].isNotEmpty()) dec(parts[20]) else null
        val confirmedIncompleteSave = if (isV3) {
            parts[21].toBooleanStrictOrNull() ?: return null
        } else {
            false
        }
        val finalizedProfileId = if (isV3 && parts[22].isNotEmpty()) dec(parts[22]) else null
        val finalizedProfileVersion = if (isV3 && parts[23].isNotEmpty()) {
            parts[23].toIntOrNull()?.takeIf { it > 0 } ?: return null
        } else {
            null
        }
        val finalizedCalibrationRevision = if (isV3 && parts[24].isNotEmpty()) {
            parts[24].toLongOrNull()?.takeIf { it >= 0L } ?: return null
        } else {
            null
        }
        val origin = runCatching { MeasurementOrigin.valueOf(parts[9]) }.getOrNull() ?: return null
        val load = if (parts[10].isEmpty()) {
            null
        } else {
            val g = parts[10].toLongOrNull() ?: return null
            if (g < 0L) return null
            WeightLoad(g)
        }
        val loadInit = parts[11].toBooleanStrictOrNull() ?: return null
        val startElapsedMs = parts[12].toLongOrNull() ?: return null
        val mode = runCatching { TrackingMode.valueOf(parts[13]) }.getOrNull() ?: return null
        val hadDevice = parts[14].toBooleanStrictOrNull() ?: return null
        val fallback = parts[15].toBooleanStrictOrNull() ?: return null

        val parsedReps = ArrayList<RepMeasurement>()
        if (parts[16].isNotEmpty()) {
            val repTokens = parts[16].split(";")
            if (repTokens.size > MAX_SAVED_LEDGER_RECORDS) return null
            for (token in repTokens) {
                val f = token.split(",")
                if (isV1 && f.size != 8 && f.size != 9) return null
                if (hasExtendedRepFields && f.size != 18) return null
                val cls = runCatching { RepClassification.valueOf(f[1]) }.getOrNull() ?: return null
                val dur = if (f[2].isEmpty()) null else f[2].toLongOrNull() ?: return null
                val con = if (f[3].isEmpty()) null else f[3].toLongOrNull() ?: return null
                val ecc = if (f[4].isEmpty()) null else f[4].toLongOrNull() ?: return null
                val ang = if (f[5].isEmpty()) null else f[5].toDoubleOrNull() ?: return null
                val lin = if (f[6].isEmpty()) null else f[6].toDoubleOrNull() ?: return null
                val org = runCatching { MeasurementOrigin.valueOf(f[7]) }.getOrNull() ?: return null
                val accel = if (f.size >= 9 && f[8].isNotEmpty()) f[8].toDoubleOrNull() ?: return null else null
                if (dur != null && dur < 0L) return null
                if (con != null && con < 0L) return null
                if (ecc != null && ecc < 0L) return null
                if (ang != null && (!ang.isFinite() || ang < 0.0)) return null
                if (lin != null && (!lin.isFinite() || lin < 0.0)) return null
                if (accel != null && (!accel.isFinite() || accel < 0.0)) return null

                val eventId = if (hasExtendedRepFields && f[9].isNotEmpty()) dec(f[9]) else null
                val repWinId = if (hasExtendedRepFields && f[10].isNotEmpty()) dec(f[10]) else null
                val connGen = if (hasExtendedRepFields && f[11].isNotEmpty()) {
                    f[11].toLongOrNull()?.takeIf { it >= 0L } ?: return null
                } else {
                    null
                }
                val streamEpoch = if (hasExtendedRepFields && f[12].isNotEmpty()) {
                    f[12].toLongOrNull()?.takeIf { it >= 0L } ?: return null
                } else {
                    null
                }
                val profileId = if (hasExtendedRepFields && f[13].isNotEmpty()) dec(f[13]) else null
                val profileVer = if (hasExtendedRepFields && f[14].isNotEmpty()) {
                    f[14].toIntOrNull()?.takeIf { it > 0 } ?: return null
                } else {
                    null
                }
                val calRev = if (hasExtendedRepFields && f[15].isNotEmpty()) {
                    f[15].toLongOrNull()?.takeIf { it >= 0L } ?: return null
                } else {
                    null
                }
                val recordedAt = if (hasExtendedRepFields && f[16].isNotEmpty()) {
                    f[16].toLongOrNull()?.takeIf { it >= 0L } ?: return null
                } else {
                    null
                }
                val metricDef = if (hasExtendedRepFields && f[17].isNotEmpty()) dec(f[17]) else null

                parsedReps.add(
                    RepMeasurement(
                        repIndex = parsedReps.size + 1,
                        classification = cls,
                        totalDurationMs = dur,
                        concentricDurationMs = con,
                        eccentricDurationMs = ecc,
                        angularRomDegrees = ang,
                        linearRomCm = lin,
                        peakAccelerationMetersPerSecondSquared = accel,
                        origin = org,
                        eventId = eventId,
                        trackingWindowId = repWinId,
                        connectionGeneration = connGen,
                        streamEpoch = streamEpoch,
                        profileId = profileId,
                        profileVersion = profileVer,
                        calibrationRevision = calRev,
                        recordedAtEpochMs = recordedAt,
                        metricDefinition = metricDef,
                    ),
                )
            }
        }

        val eventIds = if (parts[17].isEmpty()) {
            emptySet()
        } else {
            val rawIds = parts[17].split(";").map { dec(it) }.filter { it.isNotBlank() }
            if (rawIds.size > MAX_SAVED_EVENT_IDS) return null
            rawIds.toSet()
        }

        val safeStartElapsedMs = if (startElapsedMs in 0L..currentElapsedMs) {
            startElapsedMs
        } else {
            currentElapsedMs
        }

        val (derivedFull, derivedPartial) = if (hadDevice) {
            parsedReps.count { it.classification == RepClassification.FULL } to
                parsedReps.count { it.classification == RepClassification.PARTIAL }
        } else {
            fullReps to partialReps
        }

        return SetExecutionDraft(
            ownerId = ownerId,
            environment = env,
            sessionId = sessionId,
            exerciseId = exerciseId,
            setIndex = setIndex,
            trackingWindowId = windowId,
            fullReps = derivedFull,
            partialReps = derivedPartial,
            repRecords = parsedReps,
            acceptedEventIds = eventIds,
            origin = origin,
            actualLoad = load,
            hasInitializedLoad = loadInit,
            setStartedAtElapsedMs = safeStartElapsedMs,
            trackingMode = mode,
            hadDeviceTracking = hadDevice,
            isManualFallback = fallback,
            revision = revision,
            unresolvedFinalizationLoss = unresolvedFinalizationLoss,
            unresolvedLossReason = unresolvedLossReason,
            confirmedIncompleteSave = confirmedIncompleteSave,
            finalizedProfileId = finalizedProfileId,
            finalizedProfileVersion = finalizedProfileVersion,
            finalizedCalibrationRevision = finalizedCalibrationRevision,
        )
    }
}
