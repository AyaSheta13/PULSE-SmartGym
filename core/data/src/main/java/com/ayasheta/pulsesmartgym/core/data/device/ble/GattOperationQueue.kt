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

enum class GattCancelResult {
    REMOVED_BEFORE_DISPATCH,
    IN_FLIGHT_AMBIGUOUS,
    NOT_FOUND,
}

data class GattCallbackResolution(
    val status: CallbackMatchStatus,
    val operationId: Long? = null,
    val kind: GattOpKind? = null,
    val description: String? = null,
)

/**
 * Pure-Kotlin serialized GATT operation queue with strict callback matching (operation type,
 * characteristic UUID, descriptor UUID, and connection token), pre-dispatch operation IDs,
 * queue-aware cancellation, and conservative session invalidation on timeout or ambiguity.
 */
class GattOperationQueue(
    private val onAmbiguousSession: (token: Long, reason: String) -> Unit = { _, _ -> },
) {

    data class Entry(
        val id: Long,
        val token: Long,
        val kind: GattOpKind,
        val characteristicUuid: String,
        val descriptorUuid: String? = null,
        val description: String,
        val initiate: (opId: Long) -> Boolean,
        val onComplete: (opId: Long, success: Boolean, failReason: String?) -> Unit,
    )

    private val idCounter = AtomicLong(0L)
    private val lock = Any()
    private val queue = ArrayDeque<Entry>()
    private var active: Entry? = null
    private val timedOutOps = LinkedHashMap<Long, Entry>()
    private val invalidatedTokens = LinkedHashSet<Long>()

    fun nextOperationId(): Long = idCounter.incrementAndGet()

    fun activeOperationId(): Long? = synchronized(lock) { active?.id }

    fun queuedCount(): Int = synchronized(lock) { queue.size }

    fun isTokenInvalidated(token: Long): Boolean = synchronized(lock) { invalidatedTokens.contains(token) }

    fun invalidateToken(token: Long, reason: String = "GATT session invalidated") {
        val toFail = mutableListOf<Entry>()
        synchronized(lock) {
            markTokenInvalidatedLocked(token)
            if (active?.token == token) {
                active?.let { toFail.add(it) }
                active = null
            }
            val iter = queue.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.token == token) {
                    iter.remove()
                    toFail.add(entry)
                }
            }
        }
        toFail.forEach { it.onComplete(it.id, false, reason) }
    }

    private fun markTokenInvalidatedLocked(token: Long) {
        if (invalidatedTokens.add(token) && invalidatedTokens.size > 64) {
            val oldest = invalidatedTokens.firstOrNull()
            if (oldest != null) invalidatedTokens.remove(oldest)
        }
    }

    fun enqueue(
        token: Long,
        kind: GattOpKind,
        characteristicUuid: String,
        descriptorUuid: String? = null,
        description: String,
        initiate: (opId: Long) -> Boolean,
        onComplete: (opId: Long, success: Boolean, failReason: String?) -> Unit,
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
        var rejectedInvalidated = false
        val startNow: Boolean
        synchronized(lock) {
            if (invalidatedTokens.contains(token)) {
                rejectedInvalidated = true
                startNow = false
            } else {
                queue.addLast(op)
                startNow = active == null
            }
        }
        if (rejectedInvalidated) {
            onComplete(op.id, false, "GATT session token $token is already invalidated")
            return op.id
        }
        if (startNow) {
            dispatchNext()
        }
        return op.id
    }

    fun cancel(
        operationId: Long,
        reason: String = "Operation canceled",
    ): GattCancelResult {
        var removedQueued: Entry? = null
        var activeMatched: Entry? = null
        val remainingToFail = mutableListOf<Entry>()
        synchronized(lock) {
            val iter = queue.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.id == operationId) {
                    iter.remove()
                    removedQueued = entry
                    break
                }
            }
            if (removedQueued == null && active?.id == operationId) {
                activeMatched = active
                active = null
                while (queue.isNotEmpty()) {
                    remainingToFail.add(queue.removeFirst())
                }
            }
        }
        removedQueued?.let {
            it.onComplete(it.id, false, reason)
            return GattCancelResult.REMOVED_BEFORE_DISPATCH
        }
        activeMatched?.let {
            it.onComplete(it.id, false, reason)
            remainingToFail.forEach { q -> q.onComplete(q.id, false, "GATT session invalidated: $reason") }
            return GattCancelResult.IN_FLIGHT_AMBIGUOUS
        }
        return GattCancelResult.NOT_FOUND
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

    /**
     * Handles an operation timeout. Because Android GATT has no per-operation transaction ID,
     * a timed-out in-flight operation leaves the GATT session ambiguous; we fail the timed-out
     * operation, fail all queued operations on that session, and invoke [onAmbiguousSession]
     * instead of dispatching another operation on the same GATT instance.
     */
    fun onTimeout(operationId: Long, currentToken: Long): Boolean {
        val timedOut: Entry
        val queuedToFail = mutableListOf<Entry>()
        synchronized(lock) {
            val cur = active
            if (cur == null || cur.id != operationId || cur.token != currentToken) {
                return false
            }
            markTokenInvalidatedLocked(currentToken)
            active = null
            timedOut = cur
            timedOutOps[cur.id] = cur
            if (timedOutOps.size > 16) {
                val oldest = timedOutOps.keys.firstOrNull()
                if (oldest != null) timedOutOps.remove(oldest)
            }
            val iter = queue.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.token == currentToken) {
                    iter.remove()
                    queuedToFail.add(entry)
                }
            }
        }
        val reason = "GATT operation timed out: ${timedOut.description}"
        timedOut.onComplete(timedOut.id, false, reason)
        queuedToFail.forEach { it.onComplete(it.id, false, "Aborted due to prior timeout: ${timedOut.description}") }
        onAmbiguousSession(currentToken, reason)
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
        toFail.forEach { it.onComplete(it.id, false, reason) }
    }

    private fun resolveCallback(
        token: Long,
        expectedKind: GattOpKind,
        characteristicUuid: String,
        descriptorUuid: String?,
        gattStatus: Int,
        successStatus: Int,
    ): GattCallbackResolution {
        var matched: Entry? = null
        var earlyResolution: GattCallbackResolution? = null
        var ambiguousReason: String? = null
        synchronized(lock) {
            val cur = active
            if (cur == null) {
                val lateOp = timedOutOps.values.firstOrNull {
                    it.token == token &&
                        it.kind == expectedKind &&
                        it.characteristicUuid.equals(characteristicUuid, ignoreCase = true)
                }
                val reason = if (lateOp != null) {
                    "Late callback after timeout for ${lateOp.description}"
                } else {
                    "Unexpected $expectedKind callback with no active operation ($characteristicUuid)"
                }
                ambiguousReason = reason
                earlyResolution = GattCallbackResolution(
                    status = CallbackMatchStatus.AMBIGUOUS_LATE_OR_MISMATCHED,
                    operationId = lateOp?.id,
                    kind = expectedKind,
                    description = reason,
                )
            } else if (cur.token != token) {
                earlyResolution = GattCallbackResolution(
                    status = CallbackMatchStatus.IGNORED_STALE_TOKEN,
                    kind = expectedKind,
                )
            } else {
                val descMatches = expectedKind != GattOpKind.SUBSCRIBE_CCCD ||
                    (cur.descriptorUuid != null && descriptorUuid != null && cur.descriptorUuid.equals(descriptorUuid, ignoreCase = true))
                val matches = cur.kind == expectedKind &&
                    cur.characteristicUuid.equals(characteristicUuid, ignoreCase = true) &&
                    descMatches

                if (!matches) {
                    val reason = "Mismatched callback ($expectedKind, $characteristicUuid) while waiting for ${cur.description}"
                    ambiguousReason = reason
                    earlyResolution = GattCallbackResolution(
                        status = CallbackMatchStatus.AMBIGUOUS_LATE_OR_MISMATCHED,
                        operationId = cur.id,
                        kind = expectedKind,
                        description = reason,
                    )
                } else {
                    matched = cur
                    active = null
                }
            }
        }

        if (earlyResolution != null) {
            if (ambiguousReason != null) {
                invalidateToken(token, ambiguousReason!!)
                onAmbiguousSession(token, ambiguousReason!!)
            }
            return earlyResolution!!
        }

        val completed = matched!!
        val ok = gattStatus == successStatus
        completed.onComplete(
            completed.id,
            ok,
            if (ok) null else "${completed.description} failed (GATT status=$gattStatus)",
        )
        dispatchNext()
        return GattCallbackResolution(
            status = if (ok) CallbackMatchStatus.MATCHED_SUCCESS else CallbackMatchStatus.MATCHED_FAILURE,
            operationId = completed.id,
            kind = completed.kind,
            description = completed.description,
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
            val started = runCatching { next.initiate(next.id) }.getOrDefault(false)
            if (started) return
            synchronized(lock) {
                if (active?.id == next.id) {
                    active = null
                }
            }
            next.onComplete(next.id, false, "Failed to initiate GATT operation: ${next.description}")
        }
    }
}
