package io.github.zimbrel.qorvel.server.sync

import java.time.Clock

enum class Slot(val text: String) {
    Commitment("commitment"),
    Response("response"),
    Reveal("reveal"),
    ;

    companion object {
        fun of(text: String) = entries.firstOrNull { it.text == text }
    }
}

sealed interface FillResult {
    data object Left : FillResult
    data object Unknown : FillResult
    data object Taken : FillResult
    data object OutOfOrder : FillResult

    /** The slot wants the token of the device that opened the mailbox, and this is not it. */
    data object NotOpener : FillResult
}

sealed interface EnrolResult {
    class Enrolled(val vault: String, val opener: String, val device: String) : EnrolResult
    data object NotApproved : EnrolResult
    data object Invalid : EnrolResult
}

sealed interface ApproveResult {
    data object Approved : ApproveResult
    data object Unknown : ApproveResult
    data object NotOpener : ApproveResult
    data object AlreadyApproved : ApproveResult
}

/**
 * The mailboxes of device pairing (`spec/crypto/pairing-v1.md` § 2): 5 minutes, three slots filled once each and in order, one exchange of
 * an enrolment token. Kept in memory and nowhere else: a mailbox that outlives a restart would be a record of who paired when, and an
 * attempt lost to a restart is started again. An expired mailbox is gone, and answers like one that never existed.
 */
class Mailboxes(private val clock: Clock = Clock.systemUTC(), private val maxOpen: Int = MAX_OPEN) {
    private class Box(val vault: String, val opener: String, val expiresAt: Long) {
        val slots = HashMap<Slot, ByteArray>()
        var approvedDevice: String? = null
        var enrolmentHash: ByteArray? = null
        var enrolled = false
        var closeHash: ByteArray? = null
    }

    private val boxes = HashMap<String, Box>()

    private fun live(id: String): Box? {
        val now = clock.millis()
        if (boxes.size >= PURGE_ABOVE) boxes.entries.removeAll { it.value.expiresAt <= now }
        val box = boxes[id] ?: return null
        if (box.expiresAt <= now) {
            boxes.remove(id)
            return null
        }
        return box
    }

    /** Opens a mailbox for [device]; false when it already has one open that still serves, the identifier is taken, or too many are open. */
    @Synchronized
    fun open(vault: String, device: String, id: String): Boolean {
        if (live(id) != null) return false
        // The device that was awaited in it has its token: nobody comes back to it.
        boxes.values.removeAll { it.vault == vault && it.opener == device && it.enrolled }
        if (boxes.values.any { it.vault == vault && it.opener == device && it.expiresAt > clock.millis() }) return false
        if (boxes.size >= maxOpen) return false
        boxes[id] = Box(vault, device, clock.millis() + LIFETIME_MILLIS)
        return true
    }

    /** Deletes the mailbox of [vault]; one of another vault is left alone. */
    @Synchronized
    fun close(vault: String, id: String) {
        if (live(id)?.vault == vault) boxes.remove(id)
    }

    /** The devices of [vault] that have a mailbox open. */
    @Synchronized
    fun openers(vault: String): Set<String> = boxes.values.filter { it.vault == vault }.mapTo(HashSet()) { it.opener }

    /** Deletes the mailbox that [device] opened: what it had approved is not exchanged any more. */
    @Synchronized
    fun closeOf(vault: String, device: String) {
        boxes.values.removeAll { it.vault == vault && it.opener == device }
    }

    /** Deletes every mailbox of [vault], as [closeOf]. */
    @Synchronized
    fun closeAll(vault: String) {
        boxes.values.removeAll { it.vault == vault }
    }

    @Synchronized
    fun exists(id: String): Boolean = live(id) != null

    /** The slot's bytes: null when the mailbox is unknown or expired, empty when the slot is still empty. */
    @Synchronized
    fun read(id: String, slot: Slot): ByteArray? = live(id)?.let { it.slots[slot]?.copyOf() ?: ByteArray(0) }

    /** Leaves [bytes] in [slot], once; `response` only by [caller] if it is the opener, `commitment` and `reveal` by anyone. */
    @Synchronized
    fun fill(id: String, slot: Slot, bytes: ByteArray, caller: Pair<String, String>?, closeHash: ByteArray? = null): FillResult {
        val box = live(id) ?: return FillResult.Unknown
        if (slot == Slot.Response && (caller == null || caller.first != box.vault || caller.second != box.opener)) return FillResult.NotOpener
        if (slot in box.slots) return FillResult.Taken
        val before = Slot.entries.getOrNull(slot.ordinal - 1)
        if (before != null && before !in box.slots) return FillResult.OutOfOrder
        box.slots[slot] = bytes.copyOf()
        if (slot == Slot.Commitment) box.closeHash = closeHash?.copyOf()
        return FillResult.Left
    }

    /**
     * Deletes the mailbox for the device that filled `commitment`, on the proof it gave then: the token whose SHA-256 it left with the
     * commitment. Whoever only knows the identifier has no such token and no more power than before.
     */
    @Synchronized
    fun closeByCommitter(id: String, tokenHash: ByteArray): Boolean {
        val box = live(id) ?: return false
        val expected = box.closeHash ?: return false
        if (!constantTimeEquals(expected, tokenHash)) return false
        boxes.remove(id)
        return true
    }

    /** Whether [opener] approved [device] with this very hash already: it asks again when the answer was lost. */
    @Synchronized
    fun isApproved(vault: String, id: String, opener: String, device: String, enrolmentHash: ByteArray): Boolean {
        val box = live(id)?.takeIf { it.vault == vault && it.opener == opener } ?: return false
        return box.approvedDevice == device && box.enrolmentHash?.let { constantTimeEquals(it, enrolmentHash) } == true
    }

    /** The opener names the new device and the hash of the enrolment token, once. */
    @Synchronized
    fun approve(vault: String, id: String, opener: String, device: String, enrolmentHash: ByteArray): ApproveResult {
        val box = live(id)?.takeIf { it.vault == vault } ?: return ApproveResult.Unknown
        if (box.opener != opener) return ApproveResult.NotOpener
        if (box.approvedDevice != null) return ApproveResult.AlreadyApproved
        box.approvedDevice = device
        box.enrolmentHash = enrolmentHash.copyOf()
        return ApproveResult.Approved
    }

    /** One exchange: the first right token is spent, any later one is [EnrolResult.Invalid]. */
    @Synchronized
    fun enrol(id: String, tokenHash: ByteArray): EnrolResult {
        val box = live(id) ?: return EnrolResult.Invalid
        val approved = box.approvedDevice ?: return EnrolResult.NotApproved
        val expected = box.enrolmentHash
        if (box.enrolled || expected == null || !constantTimeEquals(expected, tokenHash)) return EnrolResult.Invalid
        box.enrolled = true
        return EnrolResult.Enrolled(box.vault, box.opener, approved)
    }

    /** Puts a spent exchange back when the device token could not be created: it was not an exchange. */
    @Synchronized
    fun release(id: String) {
        boxes[id]?.enrolled = false
    }

    companion object {
        const val LIFETIME_MILLIS = 300_000L
        const val MAX_SLOT_BYTES = 1_024
        const val MAX_OPEN = 10_000
        private const val PURGE_ABOVE = 1_000
    }
}
