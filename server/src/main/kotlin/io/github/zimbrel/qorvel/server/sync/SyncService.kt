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
) {
    /** Attachments being received: each is held in memory whole, up to 50 MiB, so only a few at once. */
    /** The open change streams. */
    val changes = ChangeHub()

    /** Closes the streams and the mailboxes of the devices of [vault] whose token is not good any more, whatever revoked it. */
    internal fun forgetRevoked(vault: String) {
        (changes.listeners(vault) + mailboxes.openers(vault)).filterNot { store.deviceActive(vault, it) }.forEach {
            changes.revoke(vault, it)
            mailboxes.closeOf(vault, it)
        }
    }

    val uploads = java.util.concurrent.Semaphore(MAX_UPLOADS)

    companion object {
        const val MAX_UPLOADS = 4
        const val DEFAULT_DEVICE_PER_MINUTE = 600
        const val DEFAULT_RECOVERY_PER_MINUTE = 60
        const val DEFAULT_BLOCKED_LOOKUPS_PER_MINUTE = 3000
        const val DEFAULT_QUOTA_BYTES = 1L shl 30
    }
}
