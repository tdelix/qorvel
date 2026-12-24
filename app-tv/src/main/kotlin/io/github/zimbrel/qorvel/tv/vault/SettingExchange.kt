package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.AuthorClockGuard
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingClockSkewStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingExchange
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher

/**
 * What tells the other devices the settings of this one, described by [card], and has it take theirs. [records] dates what it writes, unless the time of
 * the device by [clock] is known to be wrong. Whatever else comes to write for the others is to share the guard that is made here.
 */
internal fun settingExchange(
    database: QorvelDatabase,
    identity: DeviceIdentity,
    records: HybridLogicalClock,
    clock: Clock,
    card: DeviceCard,
    ioDispatcher: CoroutineDispatcher,
    onApplied: suspend (keys: Set<String>) -> Unit,
): DeviceSettingExchange {
    val guard = AuthorClockGuard(clock, DeviceSettingClockSkewStore(DeviceSettingStore(database, clock), ioDispatcher))
    return DeviceSettingExchange(database, identity, records, guard, card, ioDispatcher, onApplied = onApplied)
}
