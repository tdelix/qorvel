package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import java.util.Properties
import kotlin.time.Clock
import kotlin.time.Instant

/** A fresh in-memory database on the JVM driver, with its schema created. */
internal fun inMemoryDriver(): SqlDriver =
    JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), QorvelDatabase.Schema)

/** A clock that always answers the same instant. */
internal class FixedClock(private val instant: Instant) : Clock {
    override fun now(): Instant = instant
}

/** A clock a test sets. */
internal class SettableClock(@Volatile var instant: Instant = FIXED_INSTANT) : Clock {
    override fun now(): Instant = instant
}

/** 2026-12-12T10:00:00Z, an arbitrary fixed instant for the tests. */
internal val FIXED_INSTANT: Instant = Instant.fromEpochMilliseconds(1_797_069_600_000)

/** Replaces the cache of [sourceId] as an import does; returns the channels stored. */
internal suspend fun ChannelStore.replaceCache(
    sourceId: String,
    groups: List<ReadCategory> = emptyList(),
    channels: List<ReadChannel> = emptyList(),
    guideUrls: List<String> = emptyList(),
    refreshedAt: Instant = FIXED_INSTANT,
): Int {
    stage(sourceId, seal(sourceId, channels.withIndex().toList()))
    return when (val swap = commitImport(sourceId, groups, sealGuides(sourceId, guideUrls), refreshedAt)) {
        is ListSwap.Done -> swap.channels
        is ListSwap.Refused -> error("${swap.channels} channels, too few to be believed")
    }
}
