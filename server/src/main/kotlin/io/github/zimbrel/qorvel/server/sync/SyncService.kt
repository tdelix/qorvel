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
) {
    companion object {
        const val DEFAULT_DEVICE_PER_MINUTE = 600
        const val DEFAULT_RECOVERY_PER_MINUTE = 60
        const val DEFAULT_QUOTA_BYTES = 1L shl 30
    }
}
