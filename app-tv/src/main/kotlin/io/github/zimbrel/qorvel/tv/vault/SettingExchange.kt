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
 * What tells the other devices the settings of this one, described by [card], and has it take theirs. [records] dates what it writes, unless [guard],
 * which whatever else writes for the others shares, knows the time of the device to be wrong.
 */
internal fun settingExchange(
    database: QorvelDatabase,
    identity: DeviceIdentity,
    records: HybridLogicalClock,
    guard: AuthorClockGuard,
    card: DeviceCard,
    ioDispatcher: CoroutineDispatcher,
    onApplied: suspend (keys: Set<String>) -> Unit,
): DeviceSettingExchange = DeviceSettingExchange(database, identity, records, guard, card, ioDispatcher, onApplied = onApplied)

/** What tells whether the clock of the device is right enough to write for the others: the one of [database], whatever writes there. It knows from the start what a former launch did. */
internal suspend fun clockGuard(database: QorvelDatabase, clock: Clock, ioDispatcher: CoroutineDispatcher): AuthorClockGuard =
    AuthorClockGuard(clock, DeviceSettingClockSkewStore(DeviceSettingStore(database, clock), ioDispatcher)).also { it.load() }
