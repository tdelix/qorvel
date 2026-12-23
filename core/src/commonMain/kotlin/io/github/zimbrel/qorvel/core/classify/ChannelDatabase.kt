package io.github.zimbrel.qorvel.core.classify

import io.github.zimbrel.qorvel.core.epg.ChannelNames

/**
 * A channel of the open iptv-org database.
 *
 * @property country ISO 3166-1 alpha-2 code, or null when the database names none the app knows.
 * @property categories iptv-org categories (`general`, `movies`, `xxx`…), in the order of the database.
 * @property isAdult `is_nsfw` of the database.
 */
data class DatabaseChannel(val id: String, val country: String?, val categories: List<String>, val isAdult: Boolean)

/**
 * How sure a theme the wider search found is: [SAME_COUNTRY] the channel itself, by its identifier or its name in its country;
 * [OTHER_COUNTRY] its identifier or its name in other countries only, where another channel may have it; [NETWORK] the network its name begins with.
 */
enum class Nearness { SAME_COUNTRY, OTHER_COUNTRY, NETWORK }

/** A theme the wider search found, never a country: a channel of another country may have the same identifier or name. */
data class NearTheme(val theme: String, val nearness: Nearness)

/**
 * A channel of the app's own list, for the countries it covers, under its iptv-org id: what it says of the channel
 * comes before the database.
 *
 * @property names other names of the channel; for one the database lacks, under an id of the same shape, the first is its own.
 */
data class ListedChannel(val id: String, val country: String, val theme: String, val isAdult: Boolean, val names: List<String> = emptyList())

/**
 * The copy of the open iptv-org database the app carries (`core/channel-database`), read without any network, and the
 * app's own list of channels beside it. Built once and kept: tens of thousands of channels and their name keys.
 *
 * @property source what the copy was made from (address, commit and date): another one classifies everything again.
 */
class ChannelDatabase internal constructor(
    channels: List<Row>,
    listed: List<ListedChannel>,
    val source: String,
    dictionaries: ClassifyDictionaries,
    /** How the copy writes its words ([CasingTable]): upper-case word → form. */
    val casing: Map<String, String> = emptyMap(),
) {
    /** A channel and the names it is known by. */
    internal class Row(val channel: DatabaseChannel, val name: String, val altNames: List<String>, val isAdded: Boolean = false)

    /** The ids of the channels the app's own list adds. */
    private val added = channels.mapNotNullTo(HashSet()) { row -> row.channel.id.takeIf { row.isAdded } }
    private val names = ChannelNames(dictionaries)
    private val regions = dictionaries.regions.regions
    private val alpha3 = dictionaries.countries.alpha3
    private val byId: Map<String, DatabaseChannel> = channels.associate { it.channel.id to it.channel }
    private val byLowercaseId: Map<String, List<DatabaseChannel>> = channels.groupBy({ it.channel.id.lowercase() }, { it.channel })
    private val byName = HashMap<String, MutableList<DatabaseChannel>>()
    private val byAltName = HashMap<String, MutableList<DatabaseChannel>>()

    /** By the key of a name or other name, the first one written otherwise than all in capitals: names first. */
    private val casedNames = HashMap<String, String>()
    private val listed: Map<String, ListedChannel> = listed.associateBy { it.id }

    /** By the stem of their id in lowercase (`kiddojunior` for `KiddoJunior.es`): the same channel in several countries. */
    private val byStem: Map<String, List<DatabaseChannel>> = channels.groupBy({ it.channel.id.substringBefore('.').lowercase() }, { it.channel })

    /** How many channels the copy holds. */
    val size: Int get() = byId.size

    /** Every channel of the app's own list. */
    val listedChannels: Collection<ListedChannel> get() = listed.values

    init {
        // Each name read once, for both indexes.
        val altCased = HashMap<String, String>()
        channels.forEach { row ->
            index(row.channel, listOf(row.name), byName, casedNames)
            index(row.channel, row.altNames, byAltName, altCased)
        }
        altCased.forEach { (key, name) -> casedNames.getOrPut(key) { name } }
    }

    private fun index(channel: DatabaseChannel, of: List<String>, index: HashMap<String, MutableList<DatabaseChannel>>, cased: HashMap<String, String>) {
        val keys = HashSet<String>(of.size)
        of.forEach { name ->
            val key = names.compared(name)?.key ?: return@forEach
            keys += key
            if (name.any { it.isLowerCase() }) cased.getOrPut(key) { name }
        }
        keys.forEach { key -> index.getOrPut(key) { ArrayList(1) }.add(channel) }
    }

    /** The name of the database that has the key of [name], as the database writes it when not all in capitals; null for none. */
    fun casedName(name: String): String? = names.compared(name)?.key?.let(casedNames::get)

    /**
     * The channel of the database a channel of a list is, or null.
     *
     * By id first, whatever the case and without the stream suffix (`TF1.fr@SD`): the `tvg-id` of the channel, then the
     * identifier of the guide it was matched to. Otherwise by the key of its name, the names of channels before their
     * other names. A key several channels share is told apart by [detectedCountry] alone: never the first one found.
     *
     * @param detectedCountry the country the hints of the channel give (ISO code), if any.
     */
    fun find(tvgId: String?, guideId: String?, name: String?, detectedCountry: String?): DatabaseChannel? =
        byId(tvgId) ?: byId(guideId) ?: byName(name, detectedCountry)

    /**
     * The theme of a channel the exact search ([find]) does not know, from channels of the database that look like it; null when those
     * that have a theme do not all give the same. In this order: its identifier without a quality mark in its stem (`AlphaFHD.fr`), the
     * same stem in the countries of [place], the stem read as a name there; then its name without the tags of the stream (`[VOD]`, `(DD+ 5.1)`, `HDR`),
     * the marks of its language (`(French)`) nor a code of a country of its place at its end (`EGY`), in the countries of [place]; then
     * the identifier, then the name, in all the countries; at last the network its first words name (`Fictnet Recife`). [themeOf] tells the theme of a channel of the database.
     */
    fun near(tvgId: String?, name: String?, place: DetectedPlace, themeOf: (DatabaseChannel) -> String?): NearTheme? {
        val countries = countriesOf(place)
        fun List<DatabaseChannel>.agreed(): String? = mapNotNullTo(HashSet(), themeOf).singleOrNull()
        val byId = nearById(tvgId, countries, themeOf)
        if (byId?.nearness == Nearness.SAME_COUNTRY) return byId
        val cleaned = name?.let { cleaned(it, countries) }
        val key = cleaned?.let { names.compared(it) }
        if (key != null) {
            val all = byName[key.key].orEmpty() + byAltName[key.key].orEmpty()
            if (countries != null) all.filter { it.country in countries }.agreed()?.let { return NearTheme(it, Nearness.SAME_COUNTRY) }
            (byId?.theme ?: all.withoutAdded().agreed())?.let { return NearTheme(it, Nearness.OTHER_COUNTRY) }
        }
        if (byId != null) return byId
        val words = key?.words ?: return null
        // A region, or no place, is too wide for a network: any country of the database may have it.
        val networkCountries = (place as? DetectedPlace.Country)?.let { setOf(it.code) }
        for (count in words.size - 1 downTo 1) {
            val prefix = names.keyOf(words.take(count))
            if (prefix.length < MIN_NETWORK) break
            val all = byName[prefix].orEmpty() + byAltName[prefix].orEmpty()
            val found = if (networkCountries == null) all.withoutAdded() else all.filter { it.country in networkCountries }
            found.agreed()?.let { return NearTheme(it, Nearness.NETWORK) }
        }
        return null
    }

    /** By the identifier alone: the same stem in none of [countries] may be that of another channel. */
    private fun nearById(tvgId: String?, countries: Set<String>?, themeOf: (DatabaseChannel) -> String?): NearTheme? {
        val id = tvgId?.substringBefore('@')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val stem = id.substringBefore('.')
        val bare = stem.replace(QUALITY_IN_STEM, "").takeIf { it.isNotEmpty() } ?: return null
        val withoutMark = if (bare != stem) byId(bare + id.substring(stem.length)) else null
        val itsTheme = withoutMark?.let(themeOf)
        if (itsTheme != null && (countries == null || withoutMark.country in countries)) return NearTheme(itsTheme, Nearness.SAME_COUNTRY)
        val sameStem = byStem[bare.lowercase()].orEmpty()
        val sameName = names.compared(bare)?.key?.let { byName[it].orEmpty() + byAltName[it].orEmpty() }.orEmpty()
        fun List<DatabaseChannel>.agreed(): String? = mapNotNullTo(HashSet(), themeOf).singleOrNull()
        if (countries != null) {
            listOf(sameStem, sameName).firstNotNullOfOrNull { found -> found.filter { it.country in countries }.agreed() }
                ?.let { return NearTheme(it, Nearness.SAME_COUNTRY) }
        }
        return (itsTheme ?: sameStem.withoutAdded().agreed() ?: sameName.withoutAdded().agreed())?.let { NearTheme(it, Nearness.OTHER_COUNTRY) }
    }

    /** The countries a place stands for; null for none. */
    private fun countriesOf(place: DetectedPlace): Set<String>? = when (place) {
        is DetectedPlace.Country -> setOf(place.code)
        is DetectedPlace.Region -> regions[place.code]?.toSet()
        DetectedPlace.Undetermined -> null
    }

    /** [name] without what the provider adds for its stream or its language, nor a second prefix, nor a code of [countries] at its end. */
    private fun cleaned(name: String, countries: Set<String>?): String {
        var text = withoutStreamMarks(name)
        val last = text.substringAfterLast(' ', "")
        if (countries != null && last.length == ALPHA3 && last == last.uppercase() && alpha3[last] in countries) text = text.dropLast(ALPHA3).trim()
        return text
    }

    /** What the app's own list says of channel [id] of the database, or null when it does not name it. */
    fun listed(id: String): ListedChannel? = listed[id]

    private fun byId(value: String?): DatabaseChannel? {
        val id = value?.substringBefore('@')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return byId[id] ?: byLowercaseId[id.lowercase()]?.singleOrNull()
    }

    private fun byName(name: String?, detectedCountry: String?): DatabaseChannel? {
        val key = name?.let { names.compared(it) }?.key ?: return null
        val sameName = byName[key].orEmpty().agreeingWith(detectedCountry)
        return if (sameName.isNotEmpty()) sameName.singleOrNull() else byAltName[key].orEmpty().agreeingWith(detectedCountry).singleOrNull()
    }

    /** A country detected leaves out the channels of other countries; none detected leaves them all, but [withoutAdded]. */
    private fun List<DatabaseChannel>.agreeingWith(country: String?): List<DatabaseChannel> =
        if (country == null) withoutAdded() else filter { it.country == country }

    /** A channel the app's own list adds is for its country: elsewhere, it leaves the name to those of the database that have it. */
    private fun List<DatabaseChannel>.withoutAdded(): List<DatabaseChannel> = filter { it.id !in added }.ifEmpty { this }

    companion object {
        /** A quality mark at the end of the stem of an id: `AlphaFHD`. */
        private val QUALITY_IN_STEM = Regex("(?:FHD|UHD|HD|SD|4K|HEVC)$", RegexOption.IGNORE_CASE)

        private const val ALPHA3 = 3

        /** The shortest key a network is looked for by. */
        private const val MIN_NETWORK = 3

        /** Where the copy lives among the resources of core. */
        internal const val CHANNELS = "channels.csv"
        internal const val LIST = "qorvel-fr-be-ch.csv"
        internal const val SOURCE = "SOURCE"

        /** How many times this process read the copy the app carries: once at most, whatever imports and classifies. */
        internal var bundledReads = 0
            private set

        /** The copy the app carries, read at the first use, on the thread of that use: to be first used off the main thread. */
        val bundled: ChannelDatabase by lazy {
            bundledReads++
            read(
                channels = readBundledChannelDatabase(CHANNELS),
                list = readBundledChannelDatabase(LIST),
                source = readBundledChannelDatabase(SOURCE),
                dictionaries = ClassifyDictionaries.bundled,
                casing = readBundledChannelDatabase(CasingTable.FILE),
            )
        }

        /** No channel at all: the classification then goes by the other hints only. */
        fun empty(dictionaries: ClassifyDictionaries = ClassifyDictionaries.bundled) = ChannelDatabase(emptyList(), emptyList(), "", dictionaries)

        /** [channels] as [ChannelDatabaseReduction] writes them, [list] as [QorvelChannelList] does, [casing] as [CasingTable] does. */
        fun read(channels: String, list: String, source: String, dictionaries: ClassifyDictionaries, casing: String = ""): ChannelDatabase {
            val rows = Csv.records(channels).drop(1).map { fields ->
                fun field(index: Int) = fields.getOrElse(index) { "" }
                Row(
                    channel = DatabaseChannel(
                        id = field(0),
                        country = field(3).ifEmpty { null },
                        categories = field(4).split(';').filter { it.isNotEmpty() },
                        isAdult = field(5) == ChannelDatabaseReduction.ADULT,
                    ),
                    name = field(1),
                    altNames = field(2).split(';').filter { it.isNotBlank() },
                )
            }
            val listed = QorvelChannelList.read(list)
            return ChannelDatabase(named(rows, listed), listed, source.trim(), dictionaries, CasingTable.read(casing))
        }

        /** [rows] with the names [listed] adds, and the channels it names that they lack. */
        private fun named(rows: List<Row>, listed: List<ListedChannel>): List<Row> {
            val added = listed.filter { it.names.isNotEmpty() }.associateByTo(HashMap()) { it.id }
            val all = rows.map { row -> added.remove(row.channel.id)?.let { Row(row.channel, row.name, row.altNames + it.names) } ?: row }
            return all + added.values.sortedBy { it.id }.map { Row(DatabaseChannel(it.id, it.country, emptyList(), it.isAdult), it.names.first(), it.names.drop(1), isAdded = true) }
        }
    }
}

/** Reads one file of the copy among the resources of core. */
internal expect fun readBundledChannelDatabase(file: String): String
