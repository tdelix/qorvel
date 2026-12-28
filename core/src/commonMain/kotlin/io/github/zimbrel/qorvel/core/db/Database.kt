package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.EnumColumnAdapter
import app.cash.sqldelight.db.SqlDriver
import kotlin.uuid.Uuid

/** The local database on [driver], with the column adapters it needs. */
fun createDatabase(driver: SqlDriver): QorvelDatabase =
    QorvelDatabase(
        driver,
        channelAdapter = Channel.Adapter(
            catchup_modeAdapter = EnumColumnAdapter(),
            country_originAdapter = EnumColumnAdapter(),
            theme_originAdapter = EnumColumnAdapter(),
        ),
        channel_importAdapter = Channel_import.Adapter(
            catchup_modeAdapter = EnumColumnAdapter(),
            country_originAdapter = EnumColumnAdapter(),
            theme_originAdapter = EnumColumnAdapter(),
        ),
        effective_groupAdapter = Effective_group.Adapter(groupingAdapter = EnumColumnAdapter()),
        epg_matchAdapter = Epg_match.Adapter(methodAdapter = EnumColumnAdapter(), found_methodAdapter = EnumColumnAdapter()),
        sourceAdapter = Source.Adapter(
            typeAdapter = EnumColumnAdapter(),
            stream_formatAdapter = EnumColumnAdapter(),
            stream_format_overrideAdapter = EnumColumnAdapter(),
            failureAdapter = EnumColumnAdapter(),
            subscriptionAdapter = EnumColumnAdapter(),
        ),
        epg_sourceAdapter = Epg_source.Adapter(failureAdapter = EnumColumnAdapter()),
        source_epgAdapter = Source_epg.Adapter(originAdapter = EnumColumnAdapter()),
    )

/** A new random (version 4) UUID, the identifier of sources and profiles. */
fun newRecordId(): String = Uuid.random().toString()

/**
 * When something added at [now] is said to be: the first millisecond from then on that none of [others] has: no two have one
 * date, so that whoever is told of them puts them in the order of this device.
 */
internal fun dateApart(now: Long, others: Collection<Long>): Long = generateSequence(now) { it + 1 }.first { it !in others }
