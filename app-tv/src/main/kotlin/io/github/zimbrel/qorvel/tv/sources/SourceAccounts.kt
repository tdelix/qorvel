package io.github.zimbrel.qorvel.tv.sources

import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.db.subscriptionEnd
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.refresh.AnnouncedGuides
import io.github.zimbrel.qorvel.core.refresh.GuideImporter
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** What [SourceAccounts] works on, opened with the database. */
class AccountParts(
    val registry: SourceRegistry,
    val channels: ChannelStore,
    val importer: SourceImporter,
    val guides: GuideStore,
    val guideImporter: GuideImporter,
    val announced: AnnouncedGuides,
    val memoryOnly: Boolean,
    val clock: Clock,
)

/**
 * The [SourceManager] of the app. What is downloaded is so in [scope], behind the screens; how it ended is kept with the source or the guide.
 *
 * @param retried gives what it is given, again after a failure, null meanwhile.
 * @param write makes a change of the device, unless the profile in use is a child's and its pass is not given.
 * @param refreshed runs what is asked of the provider of a source or a guide for what the viewer does here: beside what plays, it could be a
 * second connection of the account.
 */
internal class SourceAccounts(
    private val scope: CoroutineScope,
    private val flow: SourceFlow,
    retried: (suspend () -> Flow<KeptSources?>) -> Flow<KeptSources?>,
    private val write: (pass: PinPass?, change: suspend () -> Boolean) -> Deferred<SettingEnd>,
    private val onDeleted: (id: String) -> Unit = {},
    private val onRefresh: suspend (id: String) -> Unit = {},
    private val refreshed: suspend (id: String, ask: suspend () -> Unit) -> Unit = { _, ask -> ask() },
    private val parts: suspend () -> AccountParts,
) : SourceManager {

    override val refreshing = MutableStateFlow(emptySet<String>())

    override val kept: Flow<KeptSources?> = retried {
        val parts = parts()
        combine(parts.registry.observe(), parts.guides.observe()) { sources, guides -> sources to guides }.conflate().map { (sources, guides) ->
            val now = parts.clock.now()
            KeptSources(
                sources.map { KeptSource(it, parts.channels.count(it.id), parts.registry.open(it.id)?.secrets == null, it.subscriptionEnd(now)) },
                guides.guides, guides.links, parts.memoryOnly,
            )
        }
    }

    override suspend fun offered(sourceId: String): List<OfferedGuide> = try {
        // One that is kept already is there to be linked.
        parts().announced.proposals(sourceId).filter { it.guideId == null }.map { proposal ->
            OfferedGuide(SourceAddress.hostNameOf(proposal.host), proposal.mayReplace) { instead, pass ->
                write(pass) {
                    behind(sourceId) { parts().announced.accept(proposal, instead) }
                    true
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    override fun refreshSource(id: String, pass: PinPass?) = write(pass) {
        val importer = parts().importer
        // Whatever becomes of its channels: its movies are asked for again as they are opened.
        onRefresh(id)
        once(id) { importer.import(id) { ask -> refreshed(id, ask) } }
        true
    }

    override fun refreshGuide(id: String, pass: PinPass?) = write(pass) {
        val importer = parts().guideImporter
        // The guide is downloading already (the import of the start, a task): no second download of it for the same wish. The screen shows
        // it as refreshing until that one ends. Another guide being downloaded changes nothing.
        if (importer.downloadingNow.value == id) once(id) { importer.downloadingNow.first { it != id } } else once(id) { importer.import(id) { ask -> refreshed(id, ask) } }
        true
    }

    override fun changeSource(id: String, change: SourceChange, pass: PinPass?) = write(pass) {
        val registry = parts().registry
        when (change) {
            is SourceChange.Interval -> registry.setRefreshInterval(id, change.every)
            is SourceChange.Offset -> {
                registry.setOffset(id, change.minutes)
                flow.reopened(id)
            }
            is SourceChange.Connections -> registry.setMaxConnections(id, change.count)
            is SourceChange.Format -> {
                val source = registry.open(id)?.source ?: return@write false
                registry.update(id, source.name, source.address(), change.chosen)
                flow.reopened(id)
            }
            is SourceChange.Name -> {
                val source = registry.open(id)?.source ?: return@write false
                registry.update(id, change.name, source.address(), source.stream_format_override)
                flow.savedChanged()
            }
            SourceChange.Delete -> {
                registry.delete(id)
                onDeleted(id)
                flow.deleted(id)
                purge()
            }
        }
        true
    }

    override fun changeGuide(id: String, change: GuideChange, pass: PinPass?) = write(pass) {
        val guides = parts().guides
        val guide = guides.get(id) ?: return@write false
        when (change) {
            is GuideChange.Interval -> guides.update(id, guide.offsetMinutes, change.every.inWholeMilliseconds)
            is GuideChange.Offset -> guides.update(id, change.minutes, guide.refreshIntervalMs)
            is GuideChange.Address -> {
                fetchOnce(id) {
                    guides.update(id, guide.offsetMinutes, guide.refreshIntervalMs, change.url)
                    true
                }
            }
            is GuideChange.Link -> {
                // One the source announces follows its credentials, linked again too.
                val isAnnounced = parts().announced.proposals(change.sourceId).any { it.guideId == id }
                if (!fetchOnce(id) { guides.link(change.sourceId, id, if (isAnnounced) GuideOrigin.ANNOUNCED else GuideOrigin.MANUAL) }) return@write false
            }
            is GuideChange.Unlink -> {
                guides.unlink(change.sourceId, id)
                takeOver(listOf(change.sourceId))
            }
            GuideChange.Delete -> {
                val users = guides.observe().first().links.filter { it.guideId == id }.map { it.sourceId }
                guides.delete(id)
                takeOver(users)
                purge()
            }
        }
        true
    }

    override fun addGuide(url: String, pass: PinPass?) = write(pass) {
        val parts = parts()
        val id = parts.guides.add(url)
        parts.registry.all().singleOrNull()?.let {
            fetchOnce(id) { parts.guides.link(it.id, id, GuideOrigin.MANUAL) }
        }
        true
    }

    /**
     * Makes [change], after which the guide [id] is due, then downloads it; false, and nothing downloaded, when it was not made. It is said to
     * be refreshed from before the change on: its task, which sees the change too, leaves the download to this one.
     */
    private suspend fun fetchOnce(id: String, change: suspend () -> Boolean): Boolean {
        val importer = parts().guideImporter
        var isLaunched = false
        refreshing.update { it + id }
        try {
            if (!change()) return false
            launchFor(id) { importer.importIfDue(id) { ask -> refreshed(id, ask) } }
            isLaunched = true
            return true
        } finally {
            if (!isLaunched) refreshing.update { it - id }
        }
    }

    /**
     * The guides [sources] still have may know the channels that lost theirs, and kept no programme of them. One given up for a channel is
     * due from then on: its task brings it.
     */
    private suspend fun takeOver(sources: List<String>) {
        val parts = parts()
        sources.flatMap { parts.guides.guidesOf(it) }.map { it.guideId }.distinct().forEach { id ->
            behind(id) {
                try {
                    parts.guideImporter.import(id) { ask -> refreshed(id, ask) }
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    parts.guides.expire(id)
                    throw e
                }
            }
        }
    }

    private suspend fun purge() {
        val importer = parts().guideImporter
        scope.launch { quietly { importer.purgeOrphans() } }
    }

    /** [behind], unless a download runs for [id]: asked for again, it would only be done twice, and a provider may block the account for it. */
    private fun once(id: String, download: suspend () -> Unit) {
        if (id !in refreshing.getAndUpdate { it + id }) launchFor(id, download)
    }

    /** Downloads for [id], which says so meanwhile. */
    private fun behind(id: String, download: suspend () -> Unit) {
        refreshing.update { it + id }
        launchFor(id, download)
    }

    private fun launchFor(id: String, download: suspend () -> Unit) {
        scope.launch {
            try {
                quietly(download)
            } finally {
                refreshing.update { it - id }
            }
        }
    }

    /** How a download ended is kept with what it was for. */
    private suspend fun quietly(step: suspend () -> Unit) {
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
    }
}
