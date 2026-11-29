package com.ayasheta.pulsesmartgym.core.data.device.ble

import java.util.concurrent.atomic.AtomicLong

enum class GattOpKind {
    SUBSCRIBE_CCCD,
    READ_CHARACTERISTIC,
    WRITE_CHARACTERISTIC,
}

enum class CallbackMatchStatus {
    MATCHED_SUCCESS,
    MATCHED_FAILURE,
    IGNORED_STALE_TOKEN,
    AMBIGUOUS_LATE_OR_MISMATCHED,
}

data class GattCallbackResolution(
    val status: CallbackMatchStatus,
    val operationId: Long? = null,
    val kind: GattOpKind? = null,
    val description: String? = null,
)

/**
 * Pure-Kotlin serialized GATT operation queue with strict callback matching (operation type,
 * characteristic UUID, descriptor UUID, and connection token) and stale-timeout protection.
 */
class GattOperationQueue {

    data class Entry(
        val id: Long,
        val token: Long,
        val kind: GattOpKind,
        val characteristicUuid: String,
        val descriptorUuid: String? = null,
        val description: String,
        val initiate: () -> Boolean,
        val onComplete: (success: Boolean, failReason: String?) -> Unit,
    )

    private val idCounter = AtomicLong(0L)
    private val lock = Any()
    private val queue = ArrayDeque<Entry>()
    private var active: Entry? = null
    private val timedOutOps = LinkedHashMap<Long, Entry>()

    fun nextOperationId(): Long = idCounter.incrementAndGet()

    fun activeOperationId(): Long? = synchronized(lock) { active?.id }

    fun enqueue(
        token: Long,
        kind: GattOpKind,
        characteristicUuid: String,
        descriptorUuid: String? = null,
        description: String,
        initiate: () -> Boolean,
        onComplete: (success: Boolean, failReason: String?) -> Unit,
    ): Long {
        val op = Entry(
            id = nextOperationId(),
            token = token,
            kind = kind,
            characteristicUuid = characteristicUuid,
            descriptorUuid = descriptorUuid,
            description = description,
            initiate = initiate,
            onComplete = onComplete,
        )
        val startNow: Boolean
        synchronized(lock) {
            queue.addLast(op)
            startNow = active == null
        }
        if (startNow) {
            dispatchNext()
        }
        return op.id
    }

    fun onDescriptorWrite(
        token: Long,
        characteristicUuid: String,
        descriptorUuid: String,
        gattStatus: Int,
        successStatus: Int = 0,
    ): GattCallbackResolution = resolveCallback(
        token = token,
        expectedKind = GattOpKind.SUBSCRIBE_CCCD,
        characteristicUuid = characteristicUuid,
        descriptorUuid = descriptorUuid,
        gattStatus = gattStatus,
        successStatus = successStatus,
    )

    fun onCharacteristicRead(
        token: Long,
        characteristicUuid: String,
        gattStatus: Int,
        successStatus: Int = 0,
    ): GattCallbackResolution = resolveCallback(
        token = token,
        expectedKind = GattOpKind.READ_CHARACTERISTIC,
        characteristicUuid = characteristicUuid,
        descriptorUuid = null,
        gattStatus = gattStatus,
        successStatus = successStatus,
    )

    fun onCharacteristicWrite(
        token: Long,
        characteristicUuid: String,
        gattStatus: Int,
        successStatus: Int = 0,
    ): GattCallbackResolution = resolveCallback(
        token = token,
        expectedKind = GattOpKind.WRITE_CHARACTERISTIC,
        characteristicUuid = characteristicUuid,
        descriptorUuid = null,
        gattStatus = gattStatus,
        successStatus = successStatus,
    )

    fun onTimeout(operationId: Long, currentToken: Long): Boolean {
        val timedOut: Entry
        synchronized(lock) {
            val cur = active
            if (cur == null || cur.id != operationId || cur.token != currentToken) {
                return false
            }
            active = null
            timedOut = cur
            timedOutOps[cur.id] = cur
            if (timedOutOps.size > 16) {
                val oldest = timedOutOps.keys.firstOrNull()
                if (oldest != null) timedOutOps.remove(oldest)
            }
        }
        timedOut.onComplete(false, "GATT operation timed out: ${timedOut.description}")
        dispatchNext()
        return true
    }

    fun clearAll(reason: String = "GATT session closed") {
        val toFail = mutableListOf<Entry>()
        synchronized(lock) {
            active?.let { toFail.add(it) }
            active = null
            while (queue.isNotEmpty()) {
                toFail.add(queue.removeFirst())
            }
            timedOutOps.clear()
        }
        toFail.forEach { it.onComplete(false, reason) }
    }

    private fun resolveCallback(
        token: Long,
        expectedKind: GattOpKind,
        characteristicUuid: String,
        descriptorUuid: String?,
        gattStatus: Int,
        successStatus: Int,
    ): GattCallbackResolution {
        val matched: Entry
        synchronized(lock) {
            val cur = active
            if (cur == null) {
                val lateOp = timedOutOps.values.firstOrNull {
                    it.token == token &&
                        it.kind == expectedKind &&
                        it.characteristicUuid.equals(characteristicUuid, ignoreCase = true)
                }
                return if (lateOp != null) {
                    GattCallbackResolution(
                        status = CallbackMatchStatus.AMBIGUOUS_LATE_OR_MISMATCHED,
                        operationId = lateOp.id,
                        kind = expectedKind,
                        description = "Late callback after timeout for ${lateOp.description}",
                    )
                } else {
                    GattCallbackResolution(
                        status = CallbackMatchStatus.AMBIGUOUS_LATE_OR_MISMATCHED,
                        kind = expectedKind,
                        description = "Unexpected $expectedKind callback with no active operation ($characteristicUuid)",
                    )
                }
            }
            if (cur.token != token) {
                return GattCallbackResolution(
                    status = CallbackMatchStatus.IGNORED_STALE_TOKEN,
                    kind = expectedKind,
                )
            }
            val descMatches = expectedKind != GattOpKind.SUBSCRIBE_CCCD ||
                (cur.descriptorUuid != null && descriptorUuid != null && cur.descriptorUuid.equals(descriptorUuid, ignoreCase = true))
            val matches = cur.kind == expectedKind &&
                cur.characteristicUuid.equals(characteristicUuid, ignoreCase = true) &&
                descMatches

            if (!matches) {
                return GattCallbackResolution(
                    status = CallbackMatchStatus.AMBIGUOUS_LATE_OR_MISMATCHED,
                    operationId = cur.id,
                    kind = expectedKind,
                    description = "Mismatched callback ($expectedKind, $characteristicUuid) while waiting for ${cur.description}",
                )
            }
            matched = cur
            active = null
        }

        val ok = gattStatus == successStatus
        matched.onComplete(
            ok,
            if (ok) null else "${matched.description} failed (GATT status=$gattStatus)",
        )
        dispatchNext()
        return GattCallbackResolution(
            status = if (ok) CallbackMatchStatus.MATCHED_SUCCESS else CallbackMatchStatus.MATCHED_FAILURE,
            operationId = matched.id,
            kind = matched.kind,
            description = matched.description,
        )
    }

    private fun dispatchNext() {
        while (true) {
            val next: Entry
            synchronized(lock) {
                if (active != null || queue.isEmpty()) return
                next = queue.removeFirst()
                active = next
            }
            val started = runCatching { next.initiate() }.getOrDefault(false)
            if (started) return
            synchronized(lock) {
                if (active?.id == next.id) {
                    active = null
                }
            }
            next.onComplete(false, "Failed to initiate GATT operation: ${next.description}")
        }
    }
}
