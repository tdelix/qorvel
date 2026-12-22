package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.CacheRead
import io.github.zimbrel.qorvel.core.db.ChannelLimits
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.GuideLink
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.OpenedGuide
import io.github.zimbrel.qorvel.core.db.OpenedSource
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.sources.InvalidEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.typedAddress
import io.github.zimbrel.qorvel.core.sources.xtream.xtreamGuideUrl
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.hostWithPortIfSpecified
import io.ktor.http.parseUrl

/** A guide source [sourceId] announces and does not use yet, for the user to accept ([AnnouncedGuides.accept]). */
class GuideProposal internal constructor(
    val sourceId: String,
    internal val address: GuideAddress,
    /** The guide at this very address when it is already kept, for another source maybe: accepting only links it. */
    val guideId: String?,
    /**
     * Guides kept that may be this one: their address no longer decrypts, or changed beyond recognition. To be
     * asked about, or the same guide is kept twice.
     */
    val mayReplace: List<String>,
) {
    /** What names the guide: its address often carries the account. */
    val host: String get() = address.host

    override fun toString(): String = "GuideProposal(known=${guideId != null}, mayReplace=${mayReplace.size})"
}

/**
 * The guides the sources announce: the header of an M3U list, the `xmltv.php` of an Xtream account. They are
 * proposed, kept once accepted, those of a new source without asking ([addOnce]), and their addresses, which copy the credentials, follow the source.
 *
 * @param importGuide imports a guide: [GuideImporter.import].
 * @param importDue imports a guide if it is due ([GuideImporter.importIfDue]), and tells nothing of a failure.
 */
class AnnouncedGuides(
    private val registry: SourceRegistry,
    private val channels: ChannelStore,
    private val guides: GuideStore,
    private val importGuide: suspend (String) -> GuideImportResult,
    private val importDue: suspend (String) -> Unit,
) {

    /**
     * What source [sourceId] announces and is not linked to, in its order; nothing when it cannot be read. To be
     * asked once the source is imported: a list announces nothing before, and a guide without channels to
     * serve keeps no programme.
     */
    suspend fun proposals(sourceId: String): List<GuideProposal> {
        val announced = registry.open(sourceId)?.let { announcedBy(it) }.orEmpty()
        if (announced.isEmpty()) return emptyList()
        val kept = guides.openAll()
        val linked = guides.guidesOf(sourceId).map { it.guideId }
        val unplaced = kept.filter { it.guide.url == null } + lostBy(sourceId, announced, kept).filter { it.guide.url != null }
        return announced.mapNotNull { address ->
            val same = kept.filter { it.address() == address }.map { it.guide.id }
            when {
                same.any { it in linked } -> null
                same.isNotEmpty() -> GuideProposal(sourceId, address, same.first(), emptyList())
                else -> GuideProposal(sourceId, address, null, unplaced.filter { it.mayBeAt(address) }.map { it.guide.id })
            }
        }
    }

    /**
     * Keeps the guide of [proposal], in place of the one named [instead] (of [GuideProposal.mayReplace]) if any,
     * links it to its source and imports it: even a guide imported before lacks the programmes of the channels only
     * this source has. [Superseded][GuideImportResult.Superseded], and nothing kept, when the source no longer
     * announces it. The failures are those of the import, which leave the guide linked.
     */
    suspend fun accept(proposal: GuideProposal, instead: String? = null): GuideImportResult {
        require(instead == null || instead in proposal.mayReplace) { "not a guide this one may replace" }
        return importGuide(link(proposal, instead) ?: return GuideImportResult.Superseded)
    }

    /**
     * Adds what source [sourceId], imported before, announces, without asking: once in its life, so that a guide
     * the user removed does not come back. Then imports the guides of the source that are due, those that did not
     * arrive at an earlier call included: the scheduled import, which Android cuts short, may never end one that is long to read.
     * A proposal that may replace a guide is left to the user.
     */
    suspend fun addOnce(sourceId: String) {
        if (!registry.guidesAdded(sourceId) && !linkAll(sourceId)) return
        val linked = guides.guidesOf(sourceId).map { it.guideId }
        guides.plans().map { it.id }.filter { it in linked }.forEach { importDue(it) }
    }

    /**
     * [addOnce] for source [shown], then for each other source already imported: the app may have been killed while
     * another than the one it opens at its start was shown.
     */
    suspend fun addDue(shown: String) {
        addOnce(shown)
        registry.all().map { it.id }.filter { it != shown && isImported(it) }.forEach { addOnce(it) }
    }

    private suspend fun isImported(sourceId: String) = registry.guidesAdded(sourceId) || channels.names(sourceId).isNotEmpty()

    /** Links the guides [addOnce] adds; false when the source changed or cannot be read: to be done again. */
    private suspend fun linkAll(sourceId: String): Boolean {
        // It would seem to announce nothing, for good.
        if (registry.open(sourceId)?.secrets == null || !channels.isReadable(sourceId)) return false
        proposals(sourceId).filter { it.mayReplace.isEmpty() }.forEach { link(it, instead = null) ?: return false }
        registry.noteGuidesAdded(sourceId)
        return true
    }

    /** Keeps and links the guide of [proposal], as [accept] tells; null when it is out of date. */
    private suspend fun link(proposal: GuideProposal, instead: String?): String? {
        val opened = registry.open(proposal.sourceId) ?: return null
        // No import of the source replaces what it announces meanwhile, and no other proposal is accepted.
        val guideId = registry.ifUnchanged(opened) { listOfNotNull(keep(proposal, instead, opened)) }?.singleOrNull() ?: return null
        return guideId.takeIf { guides.link(proposal.sourceId, it, GuideOrigin.ANNOUNCED) }
    }

    /** Returns the guide kept at the address of [proposal]; null when it is out of date. */
    private suspend fun keep(proposal: GuideProposal, instead: String?, source: OpenedSource): String? {
        if (proposal.address !in announcedBy(source)) return null
        val kept = guides.openAll()
        kept.firstOrNull { it.address() == proposal.address }?.let { return it.guide.id }
        if (instead == null) return guides.addAnnounced(proposal.sourceId, proposal.address.url)
        return kept.firstOrNull { it.guide.id == instead }?.takeIf { guides.follow(it, proposal.address.url) }?.guide?.id
    }

    /**
     * Gives the guides announced by [sourceId] the address it now announces, once its import read it: the
     * credentials of the source changed, or the vault lost its key. A guide is recognised by
     *
     * - its source, for an Xtream account, which has one guide;
     * - its host and path, the query apart;
     * - its host alone when its address no longer decrypts.
     *
     * Two candidates on either side, and nothing is changed: [proposals] names them. Nor is the address the user
     * typed, or one that another source still announces.
     */
    internal suspend fun follow(sourceId: String) {
        val opened = registry.open(sourceId) ?: return
        val announced = announcedBy(opened)
        val kept = guides.openAll()
        noteAnnounced(sourceId, announced, kept)
        val known = kept.mapNotNull { it.address() }
        val free = announced.filter { it !in known }
        if (free.isEmpty()) return
        val lost = lostBy(sourceId, announced, kept)
        val isAccount = opened.source.type == SourceType.XTREAM
        val fits = { guide: OpenedGuide, address: GuideAddress -> isAccount || guide.isRecognisedAt(address) }
        val recognised = lost.mapNotNull { guide ->
            free.singleOrNull { fits(guide, it) }?.takeIf { address -> lost.count { fits(it, address) } == 1 }?.let { guide to it }
        }
        // Alone: a proposal accepted meanwhile may have kept a guide at one of these addresses.
        registry.ifUnchanged(opened) {
            val taken = guides.openAll().mapNotNull { it.address() }
            recognised.filter { (_, address) -> address !in taken }.forEach { (guide, address) -> guides.follow(guide, address.url) }
        }
    }

    /**
     * A guide that came from the announcement of another source, and that [sourceId] now announces too, is said so: a link the other devices tell
     * does not say it, and the guide would leave [sourceId] behind when the other source changes.
     */
    private suspend fun noteAnnounced(sourceId: String, announced: List<GuideAddress>, kept: List<OpenedGuide>) {
        val manual = guides.guidesOf(sourceId).filterNot(::isAnnounced).map { it.guideId }
        kept.filter { it.guide.id in manual && it.guide.announcedBy != null && it.address() in announced }
            .forEach { guides.link(sourceId, it.guide.id, GuideOrigin.ANNOUNCED) }
    }

    /**
     * The guides of [kept] that came from an announcement and serve [sourceId] for it, at an address neither it
     * nor another source they serve announces any more, or that no longer decrypts.
     */
    private suspend fun lostBy(sourceId: String, announced: List<GuideAddress>, kept: List<OpenedGuide>): List<OpenedGuide> {
        val linked = guides.guidesOf(sourceId).filter(::isAnnounced).map { it.guideId }
        return kept.filter { it.guide.id in linked && it.guide.announcedBy != null }.filter { opened ->
            val address = opened.address()
            address == null || (address !in announced && !isAnnouncedElsewhere(opened.guide.id, address, sourceId))
        }
    }

    private suspend fun isAnnouncedElsewhere(guideId: String, address: GuideAddress, sourceId: String): Boolean =
        guides.sourcesUsing(guideId).filter { isAnnounced(it) && it.sourceId != sourceId }
            .any { link -> registry.open(link.sourceId)?.let { address in announcedBy(it) } == true }

    private fun isAnnounced(link: GuideLink) = link.origin == GuideOrigin.ANNOUNCED

    /** Distinct, in the order of the source. A list may hold anything: what is no web address is left out. */
    private suspend fun announcedBy(source: OpenedSource): List<GuideAddress> = when (source.source.type) {
        SourceType.M3U -> (channels.announcedGuides(source.source.id) as? CacheRead.Readable)?.value.orEmpty()
        SourceType.XTREAM -> {
            val secrets = source.secrets as? SourceSecrets.Xtream
            listOfNotNull(source.source.address()?.let { address -> secrets?.let { xtreamGuideUrl(address, it) } })
        }
        SourceType.STALKER -> emptyList()
    }.mapNotNull(GuideAddress::parse).distinct()

    private fun OpenedGuide.address(): GuideAddress? = guide.url?.let(GuideAddress::parse)

    private fun OpenedGuide.isRecognisedAt(address: GuideAddress): Boolean =
        if (guide.url != null) address().let { it != null && it.endpoint == address.endpoint } else guide.host.isHostOf(address)

    private fun OpenedGuide.mayBeAt(address: GuideAddress): Boolean = guide.host == null || guide.host.isHostOf(address)

    private fun String?.isHostOf(address: GuideAddress) = this != null && withoutUsualPort() == address.host.withoutUsualPort()
}

/**
 * A guide address compared by what it asks for: neither the case of its host, a default port written out nor the
 * order of its parameters makes another guide. [toString] shows nothing of it.
 */
internal class GuideAddress private constructor(val url: String, parsed: Url) {
    /** With its port when one is written. */
    val host: String = parsed.hostWithPortIfSpecified

    /** The host and the path: what stays when the credentials of a query change, or the scheme. */
    val endpoint: List<String> = listOf(host.withoutUsualPort(), parsed.encodedPath)

    private val identity: List<Any?> =
        listOf(parsed.protocol, parsed.host.lowercase(), parsed.port, parsed.user, parsed.password, parsed.encodedPath) +
            parsed.parameters.entries().associate { it.key to it.value }

    override fun equals(other: Any?): Boolean = other is GuideAddress && other.identity == identity

    override fun hashCode(): Int = identity.hashCode()

    override fun toString(): String = "GuideAddress"

    companion object {
        /** Null for anything but an `http` or `https` address. */
        fun parse(url: String): GuideAddress? =
            // parseUrl, never Url(): Url()'s failure message quotes the address.
            parseUrl(url)?.takeIf { it.protocol == URLProtocol.HTTP || it.protocol == URLProtocol.HTTPS }?.let { GuideAddress(url, it) }
    }
}

/** The address of a guide as it is kept, once [typed]; null when it cannot be one. */
fun guideAddressOf(typed: String): String? = try {
    typed.typedAddress().takeIf { GuideAddress.parse(it) != null && it.length <= ChannelLimits.MAX_ADDRESS_LENGTH }
} catch (_: InvalidEntry) {
    null
}

/** A host to be compared whatever the scheme, which may not be known. */
private fun String.withoutUsualPort(): String = lowercase().removeSuffix(":80").removeSuffix(":443")
