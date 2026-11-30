package com.ayasheta.pulsesmartgym.core.data.device.ble

/**
 * Tracks 16-bit sequence numbers, 32-bit microsecond timestamp unwrapping (including intra-batch
 * rollover and cross-packet monotonicity), duplicates, out-of-order packets, packet gaps,
 * confirmed RST resets, firmware reboots, and connection generations for `PULSE-IMU-01`.
 */
class PulseImuStreamTracker {

    data class PacketTrackingResult(
        val connectionGeneration: Long,
        val streamEpoch: Long,
        val accepted: Boolean,
        val isDuplicate: Boolean,
        val isOutOfOrder: Boolean,
        val isInvalidTimestamp: Boolean,
        val rejectionReason: String? = null,
        val missingPacketGap: Long,
        val discontinuityBefore: Boolean,
        val unwrappedTimestampsUs: List<Long>,
        val conservativeTransition: Boolean,
    )

    var connectionGeneration: Long = 0L
        private set
    var streamEpoch: Long = 0L
        private set

    private var highestSeq: Int? = null
    private val recentSeqWindow = ArrayDeque<Int>(RECENT_SEQ_WINDOW_SIZE)
    private val recentSeqSet = HashSet<Int>(RECENT_SEQ_WINDOW_SIZE * 2)

    private var lastT0RawUs: Long? = null
    private var lastAcceptedEndTimestampUs: Long? = null
    private var timestampRolloverOffsetUs: Long = 0L

    private var lastUptimeMs: Long? = null
    private var lastGyroCalApplied: Boolean? = null
    private var discontinuityPending: Boolean = false
    private var transitionGracePacketsRemaining: Int = 0

    @Synchronized
    fun onNewConnectionGeneration(generation: Long) {
        connectionGeneration = generation
        streamEpoch = 1L
        resetStreamCounters()
        lastUptimeMs = null
        lastGyroCalApplied = null
        discontinuityPending = true
        transitionGracePacketsRemaining = 0
    }

    /**
     * Called ONLY after an `RST` command is confirmed by device status (or acknowledged),
     * never before write confirmation and never on local UI diagnostics counter clear.
     */
    @Synchronized
    fun confirmSequenceReset(expectedGeneration: Long) {
        if (expectedGeneration != connectionGeneration) return
        streamEpoch += 1L
        resetStreamCounters()
        discontinuityPending = true
        transitionGracePacketsRemaining = 2
    }

    @Synchronized
    fun markExternalDiscontinuity() {
        discontinuityPending = true
    }

    @Synchronized
    fun markModeTransition() {
        transitionGracePacketsRemaining = 2
    }

    /**
     * Inspects a [DecodedPulseImuPacket.ControlStatus] for firmware reboot (uptime drop) or
     * uptime rollover. Returns `true` if a firmware reboot was detected.
     */
    @Synchronized
    fun onStatusObserved(uptimeMs: Long): Boolean {
        val prevUptime = lastUptimeMs
        lastUptimeMs = uptimeMs
        if (prevUptime != null && uptimeMs < prevUptime) {
            val diff = prevUptime - uptimeMs
            // Distinguish true 32-bit uptime rollover (~49.7 days) from firmware reboot
            val isUint32Rollover = diff > UINT32_HALF_RANGE
            if (!isUint32Rollover && diff > REBOOT_UPTIME_DROP_THRESHOLD_MS) {
                streamEpoch += 1L
                resetStreamCounters()
                discontinuityPending = true
                transitionGracePacketsRemaining = 2
                return true
            }
        }
        return false
    }

    @Synchronized
    fun trackPacket(packet: DecodedPulseImuPacket.ImuData): PacketTrackingResult {
        val seq = packet.sequenceNumber and 0xFFFF
        var isDuplicate = false
        var isOutOfOrder = false
        var missingGap = 0L

        val prevHighest = highestSeq
        val candidateHighestSeq: Int
        if (prevHighest == null) {
            candidateHighestSeq = seq
        } else {
            val forwardDelta = (seq - prevHighest) and 0xFFFF
            when {
                forwardDelta == 0 -> {
                    isDuplicate = true
                    candidateHighestSeq = prevHighest
                }
                forwardDelta in 1..0x7FFF -> {
                    missingGap = (forwardDelta - 1).toLong()
                    candidateHighestSeq = seq
                }
                else -> {
                    if (recentSeqSet.contains(seq)) {
                        isDuplicate = true
                    } else {
                        isOutOfOrder = true
                    }
                    candidateHighestSeq = prevHighest
                }
            }
        }

        // Reject duplicate or out-of-order packets BEFORE updating timestamp/seq baselines
        if (isDuplicate || isOutOfOrder) {
            if (isOutOfOrder) {
                recordSeq(seq)
            }
            return PacketTrackingResult(
                connectionGeneration = connectionGeneration,
                streamEpoch = streamEpoch,
                accepted = false,
                isDuplicate = isDuplicate,
                isOutOfOrder = isOutOfOrder,
                isInvalidTimestamp = false,
                rejectionReason = if (isDuplicate) "Duplicate sequence $seq" else "Out-of-order sequence $seq (highest=$prevHighest)",
                missingPacketGap = 0L,
                discontinuityBefore = false,
                unwrappedTimestampsUs = emptyList(),
                conservativeTransition = false,
            )
        }

        // Unwrap 32-bit microsecond timestamp & validate cross-packet monotonicity
        val t0 = packet.t0Us and 0xFFFF_FFFFL
        val prevT0 = lastT0RawUs
        var candidateRolloverOffset = timestampRolloverOffsetUs
        val unwrappedT0 = if (prevT0 == null) {
            t0
        } else if (t0 >= prevT0) {
            candidateRolloverOffset + t0
        } else {
            val backwardDiff = prevT0 - t0
            if (backwardDiff > UINT32_HALF_RANGE) {
                candidateRolloverOffset += UINT32_MODULUS
                candidateRolloverOffset + t0
            } else {
                // Unexpected backward timestamp even though sequence number advanced
                return PacketTrackingResult(
                    connectionGeneration = connectionGeneration,
                    streamEpoch = streamEpoch,
                    accepted = false,
                    isDuplicate = false,
                    isOutOfOrder = false,
                    isInvalidTimestamp = true,
                    rejectionReason = "Backward timestamp t0=$t0 < prevT0=$prevT0 at seq=$seq",
                    missingPacketGap = 0L,
                    discontinuityBefore = true.also { discontinuityPending = true },
                    unwrappedTimestampsUs = emptyList(),
                    conservativeTransition = false,
                )
            }
        }

        val unwrappedSamples = packet.samples.map { sample -> unwrappedT0 + sample.dtUs }
        val prevEndTs = lastAcceptedEndTimestampUs
        if (prevEndTs != null && unwrappedSamples.first() <= prevEndTs) {
            return PacketTrackingResult(
                connectionGeneration = connectionGeneration,
                streamEpoch = streamEpoch,
                accepted = false,
                isDuplicate = false,
                isOutOfOrder = false,
                isInvalidTimestamp = true,
                rejectionReason = "Overlapping/non-monotonic cross-packet timestamp ${unwrappedSamples.first()} <= prevEnd=$prevEndTs at seq=$seq",
                missingPacketGap = 0L,
                discontinuityBefore = true.also { discontinuityPending = true },
                unwrappedTimestampsUs = emptyList(),
                conservativeTransition = false,
            )
        }

        // Packet is valid & accepted: commit sequence and timestamp baselines
        highestSeq = candidateHighestSeq
        recordSeq(seq)
        lastT0RawUs = t0
        timestampRolloverOffsetUs = candidateRolloverOffset
        lastAcceptedEndTimestampUs = unwrappedSamples.last()

        val hasDiscontinuity = discontinuityPending || missingGap > 0L
        discontinuityPending = false

        val calChanged = lastGyroCalApplied != null && lastGyroCalApplied != packet.gyroCalApplied
        lastGyroCalApplied = packet.gyroCalApplied
        val conservative = packet.calibrating || calChanged || transitionGracePacketsRemaining > 0
        if (transitionGracePacketsRemaining > 0) {
            transitionGracePacketsRemaining -= 1
        }

        return PacketTrackingResult(
            connectionGeneration = connectionGeneration,
            streamEpoch = streamEpoch,
            accepted = true,
            isDuplicate = false,
            isOutOfOrder = false,
            isInvalidTimestamp = false,
            rejectionReason = null,
            missingPacketGap = missingGap,
            discontinuityBefore = hasDiscontinuity,
            unwrappedTimestampsUs = unwrappedSamples,
            conservativeTransition = conservative,
        )
    }

    private fun resetStreamCounters() {
        highestSeq = null
        recentSeqWindow.clear()
        recentSeqSet.clear()
        lastT0RawUs = null
        lastAcceptedEndTimestampUs = null
        timestampRolloverOffsetUs = 0L
    }

    private fun recordSeq(seq: Int) {
        if (recentSeqSet.add(seq)) {
            recentSeqWindow.addLast(seq)
            while (recentSeqWindow.size > RECENT_SEQ_WINDOW_SIZE) {
                val removed = recentSeqWindow.removeFirst()
                recentSeqSet.remove(removed)
            }
        }
    }

    companion object {
        private const val RECENT_SEQ_WINDOW_SIZE = 256
        private const val UINT32_MODULUS = 0x1_0000_0000L
        private const val UINT32_HALF_RANGE = 0x8000_0000L
        private const val REBOOT_UPTIME_DROP_THRESHOLD_MS = 2_000L
    }
}
