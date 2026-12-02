package com.ayasheta.pulsesmartgym.core.model.history

import com.ayasheta.pulsesmartgym.core.model.device.MeasurementOrigin
import com.ayasheta.pulsesmartgym.core.model.device.RepClassification
import com.ayasheta.pulsesmartgym.core.model.device.RepMeasurement
import com.ayasheta.pulsesmartgym.core.model.exercise.MuscleGroup
import com.ayasheta.pulsesmartgym.core.model.exercise.TrackingCategory
import com.ayasheta.pulsesmartgym.core.model.motion.MotionTrackingStrategyType
import com.ayasheta.pulsesmartgym.core.model.motion.PhysicalImuExerciseCatalog
import com.ayasheta.pulsesmartgym.core.model.session.PerformedSet
import com.ayasheta.pulsesmartgym.core.model.session.SessionExercise
import com.ayasheta.pulsesmartgym.core.model.session.SessionStatus
import com.ayasheta.pulsesmartgym.core.model.session.WorkoutSession
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.sqrt

enum class ProgressPeriod(val label: String) {
    WEEK("Week"),
    MONTH("Month"),
    THREE_MONTHS("3 Months"),
    ALL_TIME("All Time"),
}

data class ProgressVolumeBucket(
    val label: String,
    val volumeKg: Double,
    val isMeasured: Boolean,
)

data class ProgressConsistencyBucket(
    val label: String,
    val workoutCount: Int,
)

data class ExerciseDashboardCardSummary(
    val exerciseKey: String,
    val sourceExerciseId: String?,
    val exerciseName: String,
    val muscleGroup: MuscleGroup,
    val trackingCategory: TrackingCategory,
    val latestWeightKg: Double?,
    val bestWeightKg: Double?,
    val isLatestWeightMostRecent: Boolean,
    val sensorMetricText: String?,
    val progressionText: String?,
    val sessionCount: Int,
)

data class ProgressDashboardAnalytics(
    val period: ProgressPeriod,
    val completedWorkoutsCount: Int,
    val totalVolumeKg: Double,
    val volumeCoverage: VolumeCoverage,
    val totalLoggedReps: Int,
    val sensorTrackedReps: Int,
    val volumeBuckets: List<ProgressVolumeBucket>,
    val consistencyBuckets: List<ProgressConsistencyBucket>,
    val exerciseCards: List<ExerciseDashboardCardSummary>,
)

data class ExerciseSessionPoint(
    val sessionId: String,
    val timestampEpochMs: Long,
    val workoutName: String,
    val maxWeightKg: Double?,
    val volumeKg: Double,
    val volumeMeasured: Boolean,
    val averageRomDeg: Double?,
    val averageRepDurationMs: Long?,
    val averageConcentricMs: Long?,
    val averageEccentricMs: Long?,
    val sensorFullReps: Int,
    val sensorPartialReps: Int,
    val unclassifiedReps: Int,
    val manualReps: Int,
)

data class ExerciseSetHistoryDetail(
    val setId: String,
    val setIndex: Int,
    val weightKg: Double?,
    val fullReps: Int,
    val partialReps: Int,
    val unclassifiedReps: Int,
    val volumeKg: Double?,
    val origin: MeasurementOrigin,
    val repMeasurements: List<RepMeasurement>,
)

data class ExerciseSessionHistoryEntry(
    val sessionId: String,
    val timestampEpochMs: Long,
    val workoutName: String,
    val completedSetsCount: Int,
    val totalVolumeKg: Double,
    val volumeMeasured: Boolean,
    val averageRomDeg: Double?,
    val averageRepDurationMs: Long?,
    val averageConcentricMs: Long?,
    val averageEccentricMs: Long?,
    val sets: List<ExerciseSetHistoryDetail>,
)

data class ExerciseProgressDetailAnalytics(
    val exerciseKey: String,
    val sourceExerciseId: String?,
    val exerciseName: String,
    val muscleGroup: MuscleGroup,
    val trackingCategory: TrackingCategory,
    val trackingStrategy: MotionTrackingStrategyType?,
    val romSupported: Boolean,
    val romCompatibilityNote: String?,
    val maxWeightKg: Double?,
    val maxWeightReps: Int?,
    val bestSetVolumeKg: Double?,
    val totalVolumeKg: Double,
    val totalSessionsCount: Int,
    val averageRomDeg: Double?,
    val romStdDevDeg: Double?,
    val romSampleCount: Int,
    val averageRepDurationMs: Long?,
    val averageConcentricMs: Long?,
    val averageEccentricMs: Long?,
    val tempoRatioLabel: String?,
    val tempoStdDevMs: Long?,
    val durationSampleCount: Int,
    val sensorFullReps: Int,
    val sensorPartialReps: Int,
    val unclassifiedReps: Int,
    val manualReps: Int,
    val sessionPoints: List<ExerciseSessionPoint>,
    val historyEntries: List<ExerciseSessionHistoryEntry>,
)

object ProgressAnalytics {

    private val shortDayFmt = DateTimeFormatter.ofPattern("EEE", Locale.US)
    private val monthDayFmt = DateTimeFormatter.ofPattern("M/d", Locale.US)

    fun isSensorOrigin(origin: MeasurementOrigin): Boolean =
        origin == MeasurementOrigin.SENSOR_TELEMETRY ||
            origin == MeasurementOrigin.INCOMPLETE_SENSOR_TELEMETRY ||
            origin == MeasurementOrigin.SIMULATED_TELEMETRY

    private fun includeSet(set: PerformedSet, includeSimulated: Boolean): Boolean {
        if (!includeSimulated && set.origin == MeasurementOrigin.SIMULATED_TELEMETRY) return false
        return true
    }

    private fun filterReps(set: PerformedSet, includeSimulated: Boolean): List<RepMeasurement> =
        set.repRecords.filter { rep ->
            includeSimulated || rep.origin != MeasurementOrigin.SIMULATED_TELEMETRY
        }

    fun calculateDashboard(
        sessions: List<WorkoutSession>,
        period: ProgressPeriod,
        includeSimulated: Boolean,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ProgressDashboardAnalytics {
        val finished = sessions.filter {
            it.status == SessionStatus.COMPLETED || it.status == SessionStatus.PARTIALLY_COMPLETED
        }

        val startEpochMs = when (period) {
            ProgressPeriod.WEEK -> today.minusDays(6).atStartOfDay(zoneId).toInstant().toEpochMilli()
            ProgressPeriod.MONTH -> today.minusDays(29).atStartOfDay(zoneId).toInstant().toEpochMilli()
            ProgressPeriod.THREE_MONTHS -> today.minusDays(89).atStartOfDay(zoneId).toInstant().toEpochMilli()
            ProgressPeriod.ALL_TIME -> Long.MIN_VALUE
        }
        val endExclusiveMs = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        val periodSessions = finished.mapNotNull { session ->
            val ts = session.endedAtEpochMs ?: session.startedAtEpochMs
            if (ts < startEpochMs || ts >= endExclusiveMs) return@mapNotNull null
            val validExercises = session.exercises.mapNotNull { ex ->
                val sets = ex.performedSets.filter { includeSet(it, includeSimulated) }
                if (sets.isEmpty()) null else ex.copy(performedSets = sets)
            }
            if (validExercises.isEmpty()) null else session.copy(exercises = validExercises)
        }

        val allSets = periodSessions.flatMap { it.exercises }.flatMap { it.performedSets }
        val totalVolumeKg = WorkoutAnalytics.calculateVolumeKg(allSets)
        val measuredSets = allSets.count { it.actualLoad != null }
        val volumeCoverage = when {
            allSets.isEmpty() || measuredSets == 0 -> VolumeCoverage.NO_MEASURED_VOLUME
            measuredSets < allSets.size -> VolumeCoverage.PARTIALLY_MEASURED
            else -> VolumeCoverage.FULLY_MEASURED
        }

        var totalLoggedReps = 0
        var sensorTrackedReps = 0
        for (set in allSets) {
            val reps = filterReps(set, includeSimulated)
            if (reps.isNotEmpty()) {
                totalLoggedReps += reps.size
                sensorTrackedReps += reps.count { isSensorOrigin(it.origin) }
            } else {
                val count = set.fullReps + set.partialReps
                totalLoggedReps += count
                if (isSensorOrigin(set.origin)) {
                    sensorTrackedReps += count
                }
            }
        }

        val (volBuckets, consBuckets) = buildBuckets(
            sessions = periodSessions,
            period = period,
            today = today,
            zoneId = zoneId,
        )

        val exerciseCards = buildExerciseCards(
            sessions = periodSessions,
            includeSimulated = includeSimulated,
        )

        return ProgressDashboardAnalytics(
            period = period,
            completedWorkoutsCount = periodSessions.size,
            totalVolumeKg = totalVolumeKg,
            volumeCoverage = volumeCoverage,
            totalLoggedReps = totalLoggedReps,
            sensorTrackedReps = sensorTrackedReps,
            volumeBuckets = volBuckets,
            consistencyBuckets = consBuckets,
            exerciseCards = exerciseCards,
        )
    }

    private fun buildBuckets(
        sessions: List<WorkoutSession>,
        period: ProgressPeriod,
        today: LocalDate,
        zoneId: ZoneId,
    ): Pair<List<ProgressVolumeBucket>, List<ProgressConsistencyBucket>> {
        if (period == ProgressPeriod.WEEK) {
            val days = (6 downTo 0).map { today.minusDays(it.toLong()) }
            val byDate = sessions.groupBy { session ->
                Instant.ofEpochMilli(session.endedAtEpochMs ?: session.startedAtEpochMs)
                    .atZone(zoneId)
                    .toLocalDate()
            }
            val vol = days.map { day ->
                val daySessions = byDate[day].orEmpty()
                val daySets = daySessions.flatMap { it.exercises }.flatMap { it.performedSets }
                ProgressVolumeBucket(
                    label = day.format(shortDayFmt),
                    volumeKg = WorkoutAnalytics.calculateVolumeKg(daySets),
                    isMeasured = daySets.any { it.actualLoad != null },
                )
            }
            val cons = days.map { day ->
                ProgressConsistencyBucket(
                    label = day.format(shortDayFmt),
                    workoutCount = byDate[day]?.size ?: 0,
                )
            }
            return vol to cons
        }

        val weekCount = when (period) {
            ProgressPeriod.MONTH -> 5
            ProgressPeriod.THREE_MONTHS -> 8
            ProgressPeriod.ALL_TIME -> 8
            ProgressPeriod.WEEK -> 1
        }
        val currentWeekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val weekStarts = (weekCount - 1 downTo 0).map { currentWeekStart.minusWeeks(it.toLong()) }
        val byWeek = sessions.groupBy { session ->
            Instant.ofEpochMilli(session.endedAtEpochMs ?: session.startedAtEpochMs)
                .atZone(zoneId)
                .toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        }
        val vol = weekStarts.map { ws ->
            val wSessions = byWeek[ws].orEmpty()
            val wSets = wSessions.flatMap { it.exercises }.flatMap { it.performedSets }
            ProgressVolumeBucket(
                label = ws.format(monthDayFmt),
                volumeKg = WorkoutAnalytics.calculateVolumeKg(wSets),
                isMeasured = wSets.any { it.actualLoad != null },
            )
        }
        val cons = weekStarts.map { ws ->
            ProgressConsistencyBucket(
                label = ws.format(monthDayFmt),
                workoutCount = byWeek[ws]?.size ?: 0,
            )
        }
        return vol to cons
    }

    private fun buildExerciseCards(
        sessions: List<WorkoutSession>,
        includeSimulated: Boolean,
    ): List<ExerciseDashboardCardSummary> {
        val grouped = linkedMapOf<String, MutableList<Pair<WorkoutSession, SessionExercise>>>()
        for (session in sessions.sortedByDescending { it.endedAtEpochMs ?: it.startedAtEpochMs }) {
            for (ex in session.exercises) {
                if (ex.performedSets.isEmpty()) continue
                val key = WorkoutPerformanceAnalytics.stableExerciseKey(ex)
                grouped.getOrPut(key) { mutableListOf() }.add(session to ex)
            }
        }

        return grouped.map { (key, occurrences) ->
            val latestEx = occurrences.first().second
            val detail = calculateExerciseDetail(
                sessions = sessions,
                exerciseKey = key,
                includeSimulated = includeSimulated,
            )
            val orderedPoints = detail?.sessionPoints.orEmpty()
            val latestWeight = orderedPoints.lastOrNull { it.maxWeightKg != null }?.maxWeightKg
            val bestWeight = orderedPoints.mapNotNull { it.maxWeightKg }.maxOrNull()

            val sensorMetricText = when {
                detail == null -> null
                detail.romSupported && detail.averageRomDeg != null ->
                    "Avg ROM ${detail.averageRomDeg.toInt()}°"
                detail.averageRepDurationMs != null ->
                    "Avg ${formatSec(detail.averageRepDurationMs)}/rep"
                else -> null
            }

            val progressionText = buildProgressionIndicator(orderedPoints, detail?.romSupported == true)

            ExerciseDashboardCardSummary(
                exerciseKey = key,
                sourceExerciseId = latestEx.sourceExerciseId,
                exerciseName = latestEx.exerciseNameSnapshot,
                muscleGroup = latestEx.muscleGroupSnapshot,
                trackingCategory = latestEx.trackingCategorySnapshot,
                latestWeightKg = latestWeight,
                bestWeightKg = bestWeight,
                isLatestWeightMostRecent = latestWeight != null && bestWeight != null && latestWeight >= bestWeight,
                sensorMetricText = sensorMetricText,
                progressionText = progressionText,
                sessionCount = occurrences.map { it.first.id }.distinct().size,
            )
        }
    }

    private fun buildProgressionIndicator(
        points: List<ExerciseSessionPoint>,
        romSupported: Boolean,
    ): String? {
        if (points.size < 2) return null
        val prev = points[points.size - 2]
        val latest = points.last()
        val prevW = prev.maxWeightKg
        val latestW = latest.maxWeightKg
        if (prevW != null && latestW != null) {
            val diff = latestW - prevW
            return when {
                diff > 0.25 -> "+${formatKgShort(diff)} kg vs prior"
                diff < -0.25 -> "${formatKgShort(diff)} kg vs prior"
                else -> "Same load as prior"
            }
        }
        if (romSupported && prev.averageRomDeg != null && latest.averageRomDeg != null) {
            val romDiff = (latest.averageRomDeg - prev.averageRomDeg).toInt()
            return if (romDiff == 0) "ROM steady vs prior" else "ROM ${if (romDiff > 0) "+$romDiff" else "$romDiff"}° vs prior"
        }
        return null
    }

    fun calculateExerciseDetail(
        sessions: List<WorkoutSession>,
        exerciseKey: String,
        includeSimulated: Boolean,
    ): ExerciseProgressDetailAnalytics? {
        val finished = sessions.filter {
            it.status == SessionStatus.COMPLETED || it.status == SessionStatus.PARTIALLY_COMPLETED
        }

        val matching = mutableListOf<Pair<WorkoutSession, SessionExercise>>()
        for (session in finished) {
            val exMatches = session.exercises.filter { ex ->
                WorkoutPerformanceAnalytics.stableExerciseKey(ex) == exerciseKey &&
                    ex.performedSets.any { includeSet(it, includeSimulated) }
            }
            for (ex in exMatches) {
                val filteredSets = ex.performedSets.filter { includeSet(it, includeSimulated) }
                if (filteredSets.isNotEmpty()) {
                    matching.add(session to ex.copy(performedSets = filteredSets))
                }
            }
        }
        if (matching.isEmpty()) return null

        val sortedAsc = matching.sortedBy { it.first.endedAtEpochMs ?: it.first.startedAtEpochMs }
        val sampleEx = sortedAsc.last().second
        val catalogEntry = PhysicalImuExerciseCatalog.findEntry(sampleEx.sourceExerciseId)
        val strategy = catalogEntry?.profile?.strategyType
        val romSupported = strategy != MotionTrackingStrategyType.LINEAR_CYCLE &&
            sampleEx.trackingCategorySnapshot != TrackingCategory.LINEAR

        val allSensorReps = sortedAsc
            .flatMap { it.second.performedSets }
            .flatMap { filterReps(it, includeSimulated) }
            .filter { isSensorOrigin(it.origin) }

        val romDefs = allSensorReps
            .mapNotNull { rep ->
                val rom = rep.angularRomDegrees?.takeIf { it.isFinite() && it > 0.0 }
                if (rom != null) rep.metricDefinition else null
            }
            .toSet()
        val romCompatible = romSupported && romDefs.size <= 1
        val romNote = when {
            !romSupported -> "Angular ROM is not measured for linear-path exercises."
            !romCompatible -> "ROM values span incompatible calibration definitions and are not combined."
            else -> null
        }

        val allRomValues = if (romCompatible) {
            allSensorReps.mapNotNull { it.angularRomDegrees?.takeIf { v -> v.isFinite() && v > 0.0 } }
        } else {
            emptyList()
        }
        val allDurations = allSensorReps.mapNotNull { it.totalDurationMs?.takeIf { d -> d > 0L } }
        val allConcentrics = allSensorReps.mapNotNull { it.concentricDurationMs?.takeIf { d -> d > 0L } }
        val allEccentrics = allSensorReps.mapNotNull { it.eccentricDurationMs?.takeIf { d -> d > 0L } }

        val avgRom = allRomValues.takeIf { it.isNotEmpty() }?.average()
        val romStdDev = if (allRomValues.size >= 3) stdDev(allRomValues) else null

        val avgDur = allDurations.takeIf { it.isNotEmpty() }?.average()?.toLong()
        val tempoStdDev = if (allDurations.size >= 3) stdDev(allDurations.map { it.toDouble() }).toLong() else null
        val avgConc = allConcentrics.takeIf { it.isNotEmpty() }?.average()?.toLong()
        val avgEcc = allEccentrics.takeIf { it.isNotEmpty() }?.average()?.toLong()
        val tempoLabel = if (avgEcc != null && avgConc != null) {
            "${formatSec(avgEcc)} ecc / ${formatSec(avgConc)} conc"
        } else {
            null
        }

        var sensorFull = 0
        var sensorPartial = 0
        var unclassified = 0
        var manual = 0

        var maxWeightKg: Double? = null
        var maxWeightReps: Int? = null
        var bestSetVolumeKg: Double? = null
        var totalVolumeKg = 0.0

        val sessionPoints = mutableListOf<ExerciseSessionPoint>()
        val historyEntries = mutableListOf<ExerciseSessionHistoryEntry>()

        for ((session, ex) in sortedAsc) {
            val ts = session.endedAtEpochMs ?: session.startedAtEpochMs
            val sessionVol = WorkoutAnalytics.calculateVolumeKg(ex.performedSets)
            val sessionVolMeasured = ex.performedSets.any { it.actualLoad != null }
            totalVolumeKg += sessionVol

            val sessionMaxWeight = ex.performedSets.mapNotNull { it.actualLoad?.toKilograms() }.maxOrNull()
            for (set in ex.performedSets) {
                val w = set.actualLoad?.toKilograms()
                if (w != null) {
                    val completedReps = set.fullReps +
                        set.repRecords.count { it.classification == RepClassification.COMPLETED_UNCLASSIFIED }
                    if (maxWeightKg == null || w > maxWeightKg || (w == maxWeightKg && completedReps > (maxWeightReps ?: 0))) {
                        maxWeightKg = w
                        maxWeightReps = completedReps
                    }
                    val setVol = w * completedReps
                    if (bestSetVolumeKg == null || setVol > bestSetVolumeKg) {
                        bestSetVolumeKg = setVol
                    }
                }
            }

            val sSensorReps = ex.performedSets.flatMap { filterReps(it, includeSimulated) }.filter { isSensorOrigin(it.origin) }
            val sAllReps = ex.performedSets.flatMap { filterReps(it, includeSimulated) }
            val sRomVals = if (romCompatible) {
                sSensorReps.mapNotNull { it.angularRomDegrees?.takeIf { v -> v.isFinite() && v > 0.0 } }
            } else {
                emptyList()
            }
            val sDurs = sSensorReps.mapNotNull { it.totalDurationMs?.takeIf { d -> d > 0L } }
            val sConcs = sSensorReps.mapNotNull { it.concentricDurationMs?.takeIf { d -> d > 0L } }
            val sEccs = sSensorReps.mapNotNull { it.eccentricDurationMs?.takeIf { d -> d > 0L } }

            var sFull = 0
            var sPartial = 0
            var sUnclass = 0
            var sManual = 0
            for (set in ex.performedSets) {
                if (!includeSimulated && set.origin == MeasurementOrigin.SIMULATED_TELEMETRY) continue
                val setReps = filterReps(set, includeSimulated)
                if (setReps.isNotEmpty()) {
                    sFull += setReps.count { isSensorOrigin(it.origin) && it.classification == RepClassification.FULL }
                    sPartial += setReps.count { isSensorOrigin(it.origin) && it.classification == RepClassification.PARTIAL }
                    sUnclass += setReps.count { it.classification == RepClassification.COMPLETED_UNCLASSIFIED }
                    sManual += setReps.count { !isSensorOrigin(it.origin) }
                } else if (isSensorOrigin(set.origin)) {
                    sFull += set.fullReps
                    sPartial += set.partialReps
                } else {
                    sManual += set.fullReps + set.partialReps
                }
            }

            sensorFull += sFull
            sensorPartial += sPartial
            unclassified += sUnclass
            manual += sManual

            sessionPoints.add(
                ExerciseSessionPoint(
                    sessionId = session.id,
                    timestampEpochMs = ts,
                    workoutName = session.planNameSnapshot,
                    maxWeightKg = sessionMaxWeight,
                    volumeKg = sessionVol,
                    volumeMeasured = sessionVolMeasured,
                    averageRomDeg = sRomVals.takeIf { it.isNotEmpty() }?.average(),
                    averageRepDurationMs = sDurs.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                    averageConcentricMs = sConcs.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                    averageEccentricMs = sEccs.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                    sensorFullReps = sFull,
                    sensorPartialReps = sPartial,
                    unclassifiedReps = sUnclass,
                    manualReps = sManual,
                ),
            )

            val setDetails = ex.performedSets.sortedBy { it.setIndex }.map { set ->
                val reps = filterReps(set, includeSimulated)
                val setUnclass = reps.count { it.classification == RepClassification.COMPLETED_UNCLASSIFIED }
                val setVol = set.actualLoad?.let { load ->
                    (set.fullReps + setUnclass) * load.toKilograms()
                }
                ExerciseSetHistoryDetail(
                    setId = set.id,
                    setIndex = set.setIndex,
                    weightKg = set.actualLoad?.toKilograms(),
                    fullReps = set.fullReps,
                    partialReps = set.partialReps,
                    unclassifiedReps = setUnclass,
                    volumeKg = setVol,
                    origin = set.origin,
                    repMeasurements = reps,
                )
            }

            historyEntries.add(
                ExerciseSessionHistoryEntry(
                    sessionId = session.id,
                    timestampEpochMs = ts,
                    workoutName = session.planNameSnapshot,
                    completedSetsCount = ex.performedSets.size,
                    totalVolumeKg = sessionVol,
                    volumeMeasured = sessionVolMeasured,
                    averageRomDeg = sRomVals.takeIf { it.isNotEmpty() }?.average(),
                    averageRepDurationMs = sDurs.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                    averageConcentricMs = sConcs.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                    averageEccentricMs = sEccs.takeIf { it.isNotEmpty() }?.average()?.toLong(),
                    sets = setDetails,
                ),
            )
        }

        return ExerciseProgressDetailAnalytics(
            exerciseKey = exerciseKey,
            sourceExerciseId = sampleEx.sourceExerciseId,
            exerciseName = sampleEx.exerciseNameSnapshot,
            muscleGroup = sampleEx.muscleGroupSnapshot,
            trackingCategory = sampleEx.trackingCategorySnapshot,
            trackingStrategy = strategy,
            romSupported = romCompatible,
            romCompatibilityNote = romNote,
            maxWeightKg = maxWeightKg,
            maxWeightReps = maxWeightReps,
            bestSetVolumeKg = bestSetVolumeKg,
            totalVolumeKg = totalVolumeKg,
            totalSessionsCount = sortedAsc.map { it.first.id }.distinct().size,
            averageRomDeg = avgRom,
            romStdDevDeg = romStdDev,
            romSampleCount = allRomValues.size,
            averageRepDurationMs = avgDur,
            averageConcentricMs = avgConc,
            averageEccentricMs = avgEcc,
            tempoRatioLabel = tempoLabel,
            tempoStdDevMs = tempoStdDev,
            durationSampleCount = allDurations.size,
            sensorFullReps = sensorFull,
            sensorPartialReps = sensorPartial,
            unclassifiedReps = unclassified,
            manualReps = manual,
            sessionPoints = sessionPoints,
            historyEntries = historyEntries.sortedByDescending { it.timestampEpochMs },
        )
    }

    private fun stdDev(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        return sqrt(variance)
    }

    private fun formatSec(ms: Long): String = String.format(Locale.US, "%.1fs", ms / 1000.0)

    private fun formatKgShort(v: Double): String {
        val rounded = (v * 10.0).toInt() / 10.0
        return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
    }
}
