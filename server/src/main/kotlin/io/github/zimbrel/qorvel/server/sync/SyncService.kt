package io.github.zimbrel.qorvel.server.sync

import java.security.SecureRandom

/** What the sync routes need: the store, the creation code, the limits. */
class SyncService(
    val store: SyncStore,
    val creationCodeHash: ByteArray,
    /** Wrong creation codes and unknown tokens, by address. */
    val limiter: FailureLimiter,
    val random: SecureRandom = SecureRandom(),
    /** Requests of one device token. */
    val deviceRate: RequestLimiter = RequestLimiter(DEFAULT_DEVICE_PER_MINUTE, 60_000),
    /** Requests of one recovery token: it is used rarely. */
    val recoveryRate: RequestLimiter = RequestLimiter(DEFAULT_RECOVERY_PER_MINUTE, 60_000),
    /** Keyrings put in force by one device token: a household writes a few in a year. */
    val keyringRate: RequestLimiter = RequestLimiter(DEFAULT_KEYRINGS_PER_HOUR, 3_600_000),
    /** What a vault may keep, in bytes. */
    val quotaBytes: Long = DEFAULT_QUOTA_BYTES,
    /** Between two heartbeats of a change stream. */
    val heartbeatMillis: Long = HEARTBEAT_MILLIS,
    val mailboxes: Mailboxes = Mailboxes(),
    /** Unknown mailboxes and wrong enrolment tokens, by address. */
    val pairingFailures: FailureLimiter = FailureLimiter(20, 60_000),
    /** Requests on one mailbox: a device polls a slot every second at most. */
    val pairingRate: RequestLimiter = RequestLimiter(120, 60_000),
    /** The proxies in front of the server, whose word about the address of a visitor is believed. None by default. */
    val proxies: TrustedProxies = TrustedProxies.NONE,
    /** Tokens looked up for an address that is blocked, so that a right one still goes through: more than this and it is not looked at. */
    val blockedLookups: RequestLimiter = RequestLimiter(DEFAULT_BLOCKED_LOOKUPS_PER_MINUTE, 60_000),
    /** The large requests under way: attachments, batches and pages of the journal. */
    val memory: MemoryBudget = MemoryBudget(),
    /** How long a large body may take to come, on top of what it takes at [SLOWEST_BYTES_PER_SECOND]: a connection that died says nothing, and would hold its place for good. */
    val bodyGraceMillis: Long = 60_000,
    /** What the disk of the database has left, in bytes. */
    private val freeBytes: () -> Long = { Long.MAX_VALUE },
    /** What is to stay free there: everything else on the machine stops with a full disk, and SQLite cannot even delete. */
    private val reservedBytes: Long = DEFAULT_RESERVED_BYTES,
    /** How many vaults there may be, each with its quota. */
    val maxVaults: Long = DEFAULT_MAX_VAULTS,
) {
    /** The open change streams. */
    val changes = ChangeHub()

    /** True when [size] bytes more would leave too little on the disk. A keyring and a snapshot header are let in all the same: they are small, and shut someone out. */
    internal fun isDiskFull(size: Long): Boolean = freeBytes() - size < reservedBytes

    /** Closes the streams and the mailboxes of the devices of [vault] whose token is not good any more, whatever revoked it. */
    internal fun forgetRevoked(vault: String) {
        (changes.listeners(vault) + mailboxes.openers(vault)).filterNot { store.deviceActive(vault, it) }.forEach {
            changes.revoke(vault, it)
            mailboxes.closeOf(vault, it)
        }
    }

    companion object {
        const val SLOWEST_BYTES_PER_SECOND = 32_768L
        const val DEFAULT_DEVICE_PER_MINUTE = 600
        const val DEFAULT_RECOVERY_PER_MINUTE = 60
        const val DEFAULT_KEYRINGS_PER_HOUR = 20
        const val DEFAULT_BLOCKED_LOOKUPS_PER_MINUTE = 3000
        const val DEFAULT_QUOTA_BYTES = 1L shl 30
        const val DEFAULT_RESERVED_BYTES = 512L shl 20
        const val DEFAULT_MAX_VAULTS = 20L
    }
}
