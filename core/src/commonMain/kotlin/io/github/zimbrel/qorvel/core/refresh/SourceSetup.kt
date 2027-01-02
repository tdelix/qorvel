package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.OpenedSource
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.ResolvedEntry
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.stalker.StalkerException
import io.github.zimbrel.qorvel.core.sources.stalker.StalkerReader
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamReader

/** The source of an entry; [isNew] when it was added for it. */
data class AddedSource(val id: String, val isNew: Boolean)

/**
 * Adds the sources the user types: the entry is checked, then tried on the provider, and stored only
 * once accepted. An M3U list is not tried: its import is its test.
 *
 * Failures: `InvalidEntry`, `NetException`, `XtreamException`, `StalkerException`; none quotes a value.
 */
class SourceSetup(private val registry: SourceRegistry, private val readers: SourceReaders) {

    /**
     * Adds [entry] and returns the identifier of its source, named [name] without the spaces around and cut to
     * [MAX_NAME_LENGTH], or after its host when none is given.
     */
    suspend fun add(entry: SourceEntry, name: String? = null): String = store(tried(entry.resolve()), name)

    /** As [add], but a source that already has this address and these secrets is returned instead of a second one, its name unchanged. */
    suspend fun addOrReuse(entry: SourceEntry, name: String? = null): AddedSource {
        val accepted = tried(entry.resolve())
        val same = registry.all().firstOrNull { source ->
            source.type == accepted.secrets.type && source.address() == accepted.addresses.single() &&
                registry.open(source.id)?.secrets?.fields() == accepted.secrets.fields()
        }
        return if (same != null) AddedSource(same.id, isNew = false) else AddedSource(store(accepted, name), isNew = true)
    }

    /**
     * Replaces the secrets of source [id] by those of [entry], of the same type, once the provider accepted
     * them. The source keeps its address, not read from [entry]; a list's is its secret, and its host follows.
     */
    suspend fun renewSecrets(id: String, entry: SourceEntry) {
        val source = requireNotNull(registry.open(id)) { "no such source" }.source
        val url = source.address()?.url.orEmpty()
        val accepted = when (entry) {
            is SourceEntry.M3u -> entry.resolveAsList()
            is SourceEntry.Xtream -> tried(SourceEntry.Xtream(url, entry.username, entry.password).resolve())
            is SourceEntry.Stalker -> tried(SourceEntry.Stalker(url, entry.mac, entry.serialNumber).resolve())
        }
        replace(source, accepted)
    }

    /**
     * Gives source [id] the server and the account of [entry], of the same type, once the provider accepted them. The user's changes of its
     * list stay, by the numbers of its channels, which may be those of others there.
     */
    suspend fun move(id: String, entry: SourceEntry) {
        val source = requireNotNull(registry.open(id)) { "no such source" }.source
        val accepted = tried(if (entry is SourceEntry.M3u) entry.resolveAsList() else entry.resolve())
        // A link whose provider has no API is a list: another source, not this one elsewhere.
        if (accepted.secrets.type != source.type) throw XtreamException.InvalidResponse()
        replace(source, accepted)
    }

    /** A source still named after its host is named after the new one. */
    private suspend fun replace(source: Source, accepted: ResolvedEntry) {
        val address = accepted.addresses.single()
        val name = if (source.name == source.address()?.hostName) address.hostName else source.name
        registry.update(source.id, name, address, source.stream_format_override, accepted.secrets)
    }

    /**
     * Fails when the account of [opened] does not answer or is refused: without it, the import of an expired
     * Xtream account may only find no channel. The other types say so by themselves. What the account tells is kept.
     */
    suspend fun checkAccount(opened: OpenedSource) {
        val secrets = opened.secrets as? SourceSecrets.Xtream ?: return
        registry.readAccount(opened, readers.of(opened.source) as XtreamReader, secrets)
    }

    private suspend fun store(accepted: ResolvedEntry, name: String?): String {
        val address = accepted.addresses.single()
        return registry.add(name?.trim()?.take(MAX_NAME_LENGTH)?.ifEmpty { null } ?: address.hostName, address, accepted.secrets)
    }

    /** [entry] with the one address the provider answered at. */
    private suspend fun tried(entry: ResolvedEntry): ResolvedEntry = when (entry.secrets) {
        is SourceSecrets.M3u, is SourceSecrets.ListFile -> entry
        is SourceSecrets.Xtream -> triedXtream(entry)
        is SourceSecrets.Stalker -> ResolvedEntry(listOf(answeringPortal(entry)), entry.secrets)
    }

    /** A link whose provider has no Xtream API is a list like another; any other failure stands. */
    private suspend fun triedXtream(entry: ResolvedEntry): ResolvedEntry {
        val failure = try {
            (readers.of(SourceType.XTREAM, entry.addresses.single()) as XtreamReader).accountInfo(entry.secrets)
            return entry
        } catch (e: XtreamException.InvalidResponse) {
            e
        } catch (e: NetException.HttpStatus) {
            if (e.code != NOT_FOUND) throw e
            e
        }
        return SourceEntry.M3u(entry.listUrl ?: throw failure).resolveAsList()
    }

    /** The first address that gives a token. An unreachable host ends the search: the others are on it too. */
    private suspend fun answeringPortal(entry: ResolvedEntry): SourceAddress {
        val failures = mutableListOf<Exception>()
        for (address in entry.addresses) {
            try {
                (readers.of(SourceType.STALKER, address) as StalkerReader).connect(entry.secrets)
                return address
            } catch (e: StalkerException) {
                failures += e
            } catch (e: NetException) {
                if (e !is NetException.HttpStatus && e !is NetException.CrossHostRedirect && e !is NetException.TooManyRedirects) throw e
                failures += e
            }
        }
        throw failures.firstOrNull { it is StalkerException.AuthRefused }
            ?: failures.firstOrNull { it is StalkerException }
            ?: failures.first()
    }

    companion object {
        /** Far above what a line of the sources shows. */
        const val MAX_NAME_LENGTH = 100

        private const val NOT_FOUND = 404
    }
}
