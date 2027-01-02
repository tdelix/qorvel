package io.github.zimbrel.qorvel.core.sources

/**
 * A channel as a [SourceReader] delivers it: in memory only, the stored form comes with the
 * `channel` table. [toString] leaves out every address and header value.
 */
data class ReadChannel(
    /** Stable key: `stream_id` (Xtream), channel `id` (Stalker), `tvg-id` or a fingerprint (M3U). */
    val key: String,
    val name: String,
    val number: Int? = null,
    /** Key of the channel's [ReadCategory], or the M3U group title. */
    val groupKey: String? = null,
    val logoUrl: String? = null,
    val tvgId: String? = null,
    /** M3U `tvg-country` and `tvg-language`, as written: what the country of the channel is told by. */
    val tvgCountry: String? = null,
    val tvgLanguage: String? = null,
    val catchup: Catchup? = null,
    /** HTTP headers the stream needs (`http-user-agent`, `http-referrer`); values may be tokens. */
    val headers: Map<String, String> = emptyMap(),
    val stream: StreamRef,
    /** The provider marks the channel adult (Xtream and Stalker `is_adult`); what its name says comes besides ([io.github.zimbrel.qorvel.core.classify.AdultDetector]). */
    val adult: Boolean = false,
    /** The label of the part of its group the provider put it in, between two of its decoration lines; null outside any. */
    val section: String? = null,
    /** The provider marks it a radio (Xtream `radio_streams`, M3U `radio="true"`, Stalker `radio`). */
    val isRadio: Boolean = false,
) {
    override fun toString(): String =
        "ReadChannel(key=$key, name=$name, number=$number, groupKey=$groupKey, tvgId=$tvgId, " +
            "tvgCountry=$tvgCountry, tvgLanguage=$tvgLanguage, catchup=$catchup, headers=${headers.keys}, stream=$stream, adult=$adult, section=$section, isRadio=$isRadio)"
}

/** A provider category (group), in delivery [order]; [adult] when the provider marks it so (Stalker `censored`). */
data class ReadCategory(val key: String, val name: String, val order: Int, val adult: Boolean = false)

/**
 * Catch-up attributes. [mode] is the M3U `catchup` format, null where the source type sets it
 * (Xtream, Stalker). [source] is the M3U `catchup-source` template: it may carry credentials and
 * is stored encrypted; [toString] leaves it out.
 */
data class Catchup(val mode: CatchupMode? = null, val days: Int? = null, val source: String? = null) {
    override fun toString(): String = "Catchup(mode=$mode, days=$days, source=${if (source == null) "none" else "set"})"
}

/**
 * M3U catch-up formats supported. A format is only added once checked against a real source:
 * `xc` is not yet, and reads as unknown.
 */
enum class CatchupMode {
    DEFAULT,
    APPEND,
    SHIFT,
    FLUSSONIC,
    ;

    companion object {
        /** The mode named by an M3U `catchup` value, case ignored; null when unknown or blank. */
        fun parse(value: String?): CatchupMode? {
            val name = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        }
    }
}

/** Where a channel's stream is found: the address itself (M3U) or the provider's identifier. */
sealed interface StreamRef {

    /** M3U stream address, possibly carrying credentials; kept in memory, encrypted when stored. */
    class Address(val url: String) : StreamRef {
        override fun equals(other: Any?): Boolean = other is Address && other.url == url
        override fun hashCode(): Int = url.hashCode()
        override fun toString(): String = "StreamRef.Address"
    }

    /**
     * Xtream `stream_id`, or the link id of a Stalker `cmd` (`…/ch/<link>_`, not always the channel
     * `id`): the address is composed at playback from the vault's secrets. Characters of an
     * address or a credential path are refused, so that no such address can be stored in its place.
     */
    data class ProviderId(val id: String) : StreamRef {
        init {
            require(id.isNotBlank() && id.none { it in ADDRESS_CHARS }) { "not a provider identifier" }
        }

        private companion object {
            const val ADDRESS_CHARS = "/:?@="
        }
    }
}
