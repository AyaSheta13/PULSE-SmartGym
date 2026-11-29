package com.ayasheta.pulsesmartgym.core.data.device.ble

/**
 * Tracks 16-bit sequence numbers, 32-bit microsecond timestamp unwrapping (including intra-batch
 * rollover), duplicates, out-of-order packets, packet gaps, RST resets, firmware reboots, and
 * connection generations for `PULSE-IMU-01`.
 */
class PulseImuStreamTracker {

    data class PacketTrackingResult(
        val connectionGeneration: Long,
        val streamEpoch: Long,
        val isDuplicate: Boolean,
        val isOutOfOrder: Boolean,
        val missingPacketGap: Long,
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
    private var timestampRolloverOffsetUs: Long = 0L

    private var lastUptimeMs: Long? = null
    private var lastGyroCalApplied: Boolean? = null
    private var expectResetPending: Boolean = false
    private var transitionGracePacketsRemaining: Int = 0

    fun onNewConnectionGeneration(generation: Long) {
        connectionGeneration = generation
        streamEpoch = 1L
        resetStreamCounters()
        lastUptimeMs = null
        lastGyroCalApplied = null
    }

    fun expectSequenceReset() {
        expectResetPending = true
        transitionGracePacketsRemaining = 2
    }

    fun markModeTransition() {
        transitionGracePacketsRemaining = 2
    }

    /**
     * Inspects a [DecodedPulseImuPacket.ControlStatus] for firmware reboot (uptime drop) or
     * streaming state transitions. Returns `true` if a firmware reboot was detected.
     */
    fun onStatusObserved(uptimeMs: Long): Boolean {
        val prevUptime = lastUptimeMs
        lastUptimeMs = uptimeMs
        if (prevUptime != null && uptimeMs + REBOOT_UPTIME_DROP_THRESHOLD_MS < prevUptime) {
            streamEpoch += 1L
            resetStreamCounters()
            transitionGracePacketsRemaining = 2
            return true
        }
        return false
    }

    fun trackPacket(packet: DecodedPulseImuPacket.ImuData): PacketTrackingResult {
        if (expectResetPending) {
            expectResetPending = false
            streamEpoch += 1L
            resetStreamCounters()
        }

        val seq = packet.sequenceNumber and 0xFFFF
        var isDuplicate = false
        var isOutOfOrder = false
        var missingGap = 0L

        val prevHighest = highestSeq
        if (prevHighest == null) {
            highestSeq = seq
            recordSeq(seq)
        } else {
            val forwardDelta = (seq - prevHighest) and 0xFFFF
            when {
                forwardDelta == 0 -> {
                    isDuplicate = true
                }
                forwardDelta in 1..0x7FFF -> {
                    missingGap = (forwardDelta - 1).toLong()
                    highestSeq = seq
                    recordSeq(seq)
                }
                else -> {
                    // Backward relative to highestSeq (within recent window or stale)
                    if (recentSeqSet.contains(seq)) {
                        isDuplicate = true
                    } else {
                        isOutOfOrder = true
                        recordSeq(seq)
                    }
                }
            }
        }

        // Unwrap 32-bit microsecond timestamp (distinguishing modular rollover from stale/OOO packet)
        val t0 = packet.t0Us and 0xFFFF_FFFFL
        val prevT0 = lastT0RawUs
        val unwrappedT0 = if (prevT0 == null) {
            lastT0RawUs = t0
            t0
        } else if (t0 >= prevT0) {
            // Normal forward progression (or equal)
            if (!isOutOfOrder && !isDuplicate) {
                lastT0RawUs = t0
            }
            timestampRolloverOffsetUs + t0
        } else {
            val backwardDiff = prevT0 - t0
            if (backwardDiff > UINT32_HALF_RANGE && !isOutOfOrder && !isDuplicate) {
                // Valid 32-bit wrap (~71.58 min)
                timestampRolloverOffsetUs += UINT32_MODULUS
                lastT0RawUs = t0
                timestampRolloverOffsetUs + t0
            } else {
                // Out-of-order / delayed frame before current timestamp
                timestampRolloverOffsetUs + t0
            }
        }

        val unwrappedSamples = packet.samples.map { sample ->
            unwrappedT0 + sample.dtUs
        }

        val calChanged = lastGyroCalApplied != null && lastGyroCalApplied != packet.gyroCalApplied
        lastGyroCalApplied = packet.gyroCalApplied
        val conservative = packet.calibrating || calChanged || transitionGracePacketsRemaining > 0
        if (transitionGracePacketsRemaining > 0) {
            transitionGracePacketsRemaining -= 1
        }

        return PacketTrackingResult(
            connectionGeneration = connectionGeneration,
            streamEpoch = streamEpoch,
            isDuplicate = isDuplicate,
            isOutOfOrder = isOutOfOrder,
            missingPacketGap = missingGap,
            unwrappedTimestampsUs = unwrappedSamples,
            conservativeTransition = conservative,
        )
    }

    private fun resetStreamCounters() {
        highestSeq = null
        recentSeqWindow.clear()
        recentSeqSet.clear()
        lastT0RawUs = null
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
