package io.github.zimbrel.qorvel.tv.sources

import io.github.zimbrel.qorvel.core.db.Guide
import io.github.zimbrel.qorvel.core.db.GuideLink
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.SubscriptionEnd
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration

/**
 * A source, the number of [channels] of its list, whether the vault [lacksSecrets] of it, which are then to be typed again, and what is
 * known of the end of its [subscription] when it was read.
 */
class KeptSource(val source: Source, val channels: Int, val lacksSecrets: Boolean, val subscription: SubscriptionEnd = SubscriptionEnd.Unread)

/** All that is kept of the sources and the guides; [memoryOnly]: this device cannot keep secrets. */
class KeptSources(val sources: List<KeptSource>, val guides: List<Guide>, val links: List<GuideLink>, val memoryOnly: Boolean) {
    fun guidesOf(sourceId: String): List<Guide> = links.filter { it.sourceId == sourceId }.mapNotNull { link -> guides.firstOrNull { it.id == link.guideId } }

    fun sourcesOf(guideId: String): List<KeptSource> = links.filter { it.guideId == guideId }.mapNotNull { link -> sources.firstOrNull { it.source.id == link.sourceId } }
}

/** A guide a source announces without being linked to it. [accept] takes it, in place of one of those it [mayReplace], by their identifiers, or beside them. */
class OfferedGuide(val host: String, val mayReplace: List<String>, val accept: (instead: String?, pass: PinPass?) -> Deferred<SettingEnd>)

/** What can be changed of a source from its screen, its address and its account aside: they are typed in the form. */
sealed interface SourceChange {
    class Interval(val every: Duration) : SourceChange
    class Offset(val minutes: Int) : SourceChange
    class Connections(val count: Int) : SourceChange

    /** Null for the one the account gives. */
    class Format(val chosen: XtreamStreamFormat?) : SourceChange
    class Name(val name: String) : SourceChange

    /** For good, with the guide it announced unless another source uses it, and what every profile changed of its list. */
    data object Delete : SourceChange
}

sealed interface GuideChange {
    class Interval(val every: Duration) : GuideChange
    class Offset(val minutes: Int) : GuideChange

    /** The guide is the user's from then on, whoever announced it. */
    class Address(val url: String) : GuideChange
    class Link(val sourceId: String) : GuideChange
    class Unlink(val sourceId: String) : GuideChange
    data object Delete : GuideChange
}

/**
 * The sources and the guides as the user manages them. Each change goes on whatever becomes of the screen, and does nothing from a child's
 * profile without its pass.
 */
interface SourceManager {
    /** Now and after each change; null when they cannot be read. */
    val kept: Flow<KeptSources?>

    /** The sources and the guides being downloaded because they were asked to be, by their identifiers. */
    val refreshing: Flow<Set<String>>

    /** The guides the source [sourceId] announces without being linked to them. */
    suspend fun offered(sourceId: String): List<OfferedGuide>

    /** Returns once it is asked for: [kept] tells how it ended. */
    fun refreshSource(id: String, pass: PinPass?): Deferred<SettingEnd>
    fun refreshGuide(id: String, pass: PinPass?): Deferred<SettingEnd>
    fun changeSource(id: String, change: SourceChange, pass: PinPass?): Deferred<SettingEnd>
    fun changeGuide(id: String, change: GuideChange, pass: PinPass?): Deferred<SettingEnd>

    /** Keeps the guide at [url], for the source alone when there is one. */
    fun addGuide(url: String, pass: PinPass?): Deferred<SettingEnd>
}
