package com.ayasheta.pulsesmartgym.core.data.device.ble

import com.ayasheta.pulsesmartgym.core.model.device.ImuSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.util.concurrent.atomic.AtomicLong

/**
 * Bounded asynchronous streaming capture writer for H2 physical BLE sessions.
 *
 * Writes accepted/decoded samples to `samples.csv` and raw packets + lifecycle/status events
 * to `events.jsonl` without retaining the capture in memory and without blocking BLE processing.
 */
class PulseCaptureWriter(
    private val baseDir: File,
    private val monotonicTimeNs: () -> Long = { System.nanoTime() },
) {
    data class CaptureStats(
        val isCapturing: Boolean = false,
        val captureDirPath: String? = null,
        val elapsedMs: Long = 0L,
        val capturedPacketCount: Long = 0L,
        val capturedSampleCount: Long = 0L,
        val writeErrorCount: Long = 0L,
        val overflowCount: Long = 0L,
        val lastError: String? = null,
    )

    private sealed interface CaptureItem {
        data class CsvLine(val line: String) : CaptureItem
        data class JsonlLine(val line: String) : CaptureItem
        data object FlushAndClose : CaptureItem
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var channel: Channel<CaptureItem>? = null
    private var writerJob: Job? = null

    @Volatile
    private var isCapturing: Boolean = false
    private var currentDir: File? = null
    private var startedAtNs: Long = 0L

    private val packetCounter = AtomicLong(0L)
    private val sampleCounter = AtomicLong(0L)
    private val errorCounter = AtomicLong(0L)
    private val overflowCounter = AtomicLong(0L)
    @Volatile
    private var lastError: String? = null

    fun startCapture(sessionLabel: String = "pulse_h2"): Result<File> {
        if (isCapturing) {
            return Result.success(requireNotNull(currentDir))
        }
        return runCatching {
            val timestamp = System.currentTimeMillis()
            val dir = File(baseDir, "${sessionLabel}_$timestamp").apply { mkdirs() }
            val samplesFile = File(dir, "samples.csv")
            val eventsFile = File(dir, "events.jsonl")

            val csvWriter = BufferedWriter(FileWriter(samplesFile, false))
            val jsonlWriter = BufferedWriter(FileWriter(eventsFile, false))
            csvWriter.write(CSV_HEADER)
            csvWriter.newLine()
            csvWriter.flush()

            packetCounter.set(0L)
            sampleCounter.set(0L)
            errorCounter.set(0L)
            overflowCounter.set(0L)
            lastError = null
            startedAtNs = monotonicTimeNs()
            currentDir = dir

            val ch = Channel<CaptureItem>(
                capacity = WRITE_QUEUE_CAPACITY,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
                onUndeliveredElement = { overflowCounter.incrementAndGet() },
            )
            channel = ch
            isCapturing = true

            writerJob = scope.launch {
                try {
                    for (item in ch) {
                        when (item) {
                            is CaptureItem.CsvLine -> {
                                runCatching {
                                    csvWriter.write(item.line)
                                    csvWriter.newLine()
                                }.onFailure { err ->
                                    errorCounter.incrementAndGet()
                                    lastError = err.message ?: "CSV write error"
                                }
                            }
                            is CaptureItem.JsonlLine -> {
                                runCatching {
                                    jsonlWriter.write(item.line)
                                    jsonlWriter.newLine()
                                }.onFailure { err ->
                                    errorCounter.incrementAndGet()
                                    lastError = err.message ?: "JSONL write error"
                                }
                            }
                            is CaptureItem.FlushAndClose -> break
                        }
                    }
                } finally {
                    runCatching { csvWriter.flush(); csvWriter.close() }
                    runCatching { jsonlWriter.flush(); jsonlWriter.close() }
                }
            }
            dir
        }
    }

    fun recordPacketEvent(
        characteristicUuid: String,
        rawHex: String,
        localMonotonicNs: Long,
        connectionGeneration: Long,
        streamEpoch: Long,
        sequenceNumber: Int?,
        accepted: Boolean,
        rejectionReason: String?,
        sampleCount: Int,
    ) {
        val ch = channel ?: return
        if (!isCapturing) return
        packetCounter.incrementAndGet()
        val escapedReason = rejectionReason?.replace("\"", "\\\"")
        val line = buildString {
            append("{\"type\":\"packet\"")
            append(",\"local_monotonic_ns\":").append(localMonotonicNs)
            append(",\"char_uuid\":\"").append(characteristicUuid).append('"')
            append(",\"conn_gen\":").append(connectionGeneration)
            append(",\"stream_epoch\":").append(streamEpoch)
            append(",\"seq\":").append(sequenceNumber ?: -1)
            append(",\"sample_count\":").append(sampleCount)
            append(",\"accepted\":").append(accepted)
            append(",\"rejection_reason\":").append(if (escapedReason == null) "null" else "\"$escapedReason\"")
            append(",\"hex\":\"").append(rawHex).append('"')
            append('}')
        }
        if (!ch.trySend(CaptureItem.JsonlLine(line)).isSuccess) {
            overflowCounter.incrementAndGet()
        }
    }

    fun recordSample(sample: ImuSample, localMonotonicNs: Long, accepted: Boolean) {
        val ch = channel ?: return
        if (!isCapturing) return
        sampleCounter.incrementAndGet()
        val line = buildString {
            append(localMonotonicNs).append(',')
            append(sample.connectionGeneration).append(',')
            append(sample.streamEpoch).append(',')
            append(sample.sequenceNumber).append(',')
            append(sample.batchSampleIndex).append(',')
            append(sample.deviceTimestampUs).append(',')
            append(sample.unwrappedTimestampUs).append(',')
            append(sample.rawAx).append(',').append(sample.rawAy).append(',').append(sample.rawAz).append(',')
            append(sample.rawGx).append(',').append(sample.rawGy).append(',').append(sample.rawGz).append(',')
            append(sample.accelXMps2).append(',').append(sample.accelYMps2).append(',').append(sample.accelZMps2).append(',')
            append(sample.gyroXDps).append(',').append(sample.gyroYDps).append(',').append(sample.gyroZDps).append(',')
            append(sample.quality.gyroCalApplied).append(',')
            append(sample.quality.rawMode).append(',')
            append(sample.quality.calibrating).append(',')
            append(sample.quality.imuError).append(',')
            append(sample.quality.saturated).append(',')
            append(sample.discontinuityBefore).append(',')
            append(accepted)
        }
        if (!ch.trySend(CaptureItem.CsvLine(line)).isSuccess) {
            overflowCounter.incrementAndGet()
        }
    }

    fun recordLifecycleEvent(
        eventType: String,
        detail: String,
        localMonotonicNs: Long,
        connectionGeneration: Long,
        streamEpoch: Long,
        extraJsonFields: String = "",
    ) {
        val ch = channel ?: return
        if (!isCapturing) return
        val escapedDetail = detail.replace("\"", "\\\"")
        val line = buildString {
            append("{\"type\":\"").append(eventType).append('"')
            append(",\"local_monotonic_ns\":").append(localMonotonicNs)
            append(",\"conn_gen\":").append(connectionGeneration)
            append(",\"stream_epoch\":").append(streamEpoch)
            append(",\"detail\":\"").append(escapedDetail).append('"')
            if (extraJsonFields.isNotBlank()) {
                append(',').append(extraJsonFields)
            }
            append('}')
        }
        if (!ch.trySend(CaptureItem.JsonlLine(line)).isSuccess) {
            overflowCounter.incrementAndGet()
        }
    }

    suspend fun stopCapture(): CaptureStats {
        if (!isCapturing) return currentStats()
        isCapturing = false
        channel?.trySend(CaptureItem.FlushAndClose)
        channel?.close()
        writerJob?.join()
        writerJob = null
        channel = null
        return currentStats()
    }

    fun currentStats(): CaptureStats {
        val elapsed = if (isCapturing) {
            ((monotonicTimeNs() - startedAtNs).coerceAtLeast(0L)) / 1_000_000L
        } else {
            0L
        }
        return CaptureStats(
            isCapturing = isCapturing,
            captureDirPath = currentDir?.absolutePath,
            elapsedMs = elapsed,
            capturedPacketCount = packetCounter.get(),
            capturedSampleCount = sampleCounter.get(),
            writeErrorCount = errorCounter.get(),
            overflowCount = overflowCounter.get(),
            lastError = lastError,
        )
    }

    companion object {
        private const val WRITE_QUEUE_CAPACITY = 1024
        const val CSV_HEADER =
            "local_monotonic_ns,conn_gen,stream_epoch,seq,batch_idx,device_ts_us,unwrapped_ts_us," +
                "raw_ax,raw_ay,raw_az,raw_gx,raw_gy,raw_gz," +
                "ax_mps2,ay_mps2,az_mps2,gx_dps,gy_dps,gz_dps," +
                "gyro_cal_applied,raw_mode,calibrating,imu_error,saturated,discontinuity_before,accepted"
    }
}
