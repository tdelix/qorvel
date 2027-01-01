package io.github.zimbrel.qorvel.core.overlay

/**
 * The identifiers of the overlay: parts separated by [SEPARATOR], which is encoded inside them, so that two
 * things never share one identifier, whatever a provider puts in its keys. They are the same on every device and in the
 * journal they will exchange: changing one loses what the user wrote under it.
 */
object OverlayPath {
    private const val SEPARATOR = '/'

    fun encode(parts: List<String>): String = parts.joinToString("$SEPARATOR") { it.replace("%", "%25").replace("/", "%2F") }

    fun encode(vararg parts: String): String = encode(parts.asList())

    /** The parts of [text]; whoever reads them checks that they encode back to it. */
    fun decode(text: String): List<String> = text.split(SEPARATOR).map { it.replace("%2F", "/").replace("%25", "%") }
}

/** What a gesture hides or moves: an element of a set, or the field holding a position in an [OverlayRecord.Order]. */
sealed interface ListItem {
    fun encode(): String

    companion object {
        /** The item [encode] wrote, or `null` if [text] is none. */
        fun decode(text: String): ListItem? = read(OverlayPath.decode(text))?.takeIf { it.encode() == text }

        fun read(parts: List<String>): ListItem? = when (parts.size) {
            2 -> when (parts[0]) {
                COUNTRY -> Country(parts[1].ifEmpty { null })
                THEME -> Theme(parts[1].ifEmpty { null })
                else -> null
            }
            3 -> inSource(parts) ?: when (parts[0]) {
                CHANNEL -> Channel(parts[1], parts[2])
                GROUP -> ProviderGroup(parts[1], parts[2])
                COUNTRY_THEME -> CountryTheme(parts[1].ifEmpty { null }, parts[2].ifEmpty { null })
                else -> TitleKind.entries.firstNotNullOfOrNull { kind ->
                    when (parts[0]) {
                        kind.category -> TitleCategory(kind, parts[1], parts[2])
                        kind.title -> Title(kind, parts[1], parts[2])
                        else -> null
                    }
                }
            }
            else -> inSource(parts)
        }

        /** An item in a source: the prefix is on the type of the item, whose other parts follow the source. */
        private fun inSource(parts: List<String>): InSource? {
            val isShown = parts[0].startsWith(SHOWN_PREFIX)
            if (!isShown && !parts[0].startsWith(SOURCE_PREFIX)) return null
            val type = parts[0].removePrefix(if (isShown) SHOWN_PREFIX else SOURCE_PREFIX)
            return (read(listOf(type) + parts.drop(2)) as? DetectedGroup)?.let { InSource(parts[1], it, isShown) }
        }
    }
}

/** What a provider delivers, known by its source and its stable key there. */
sealed interface ProviderItem : ListItem {
    val sourceId: String
    val key: String
}

/** A list the user may put in order; one that is a group of the channel list orders the channels of that group. */
sealed interface OrderContainer {
    fun encode(): String

    /** The channels of the favourites. */
    data object Favourites : OrderContainer {
        override fun encode() = FAVOURITES
    }

    /** The groups of the list, those of every ranking together. The personal ones have a position of their own. */
    data object Groups : OrderContainer {
        override fun encode() = GROUPS
    }

    /**
     * The channels the profile watched last, as the list is shown: made from the history of the device, never written, so its key is
     * not read back.
     */
    data object Recent : OrderContainer {
        override fun encode() = RECENT
    }

    /** A list the profile made, where a screen shows it among the groups: its order is in its own record, so its key is not read back either. */
    data class OfPlaylist(val id: String) : OrderContainer {
        override fun encode() = EffectivePlaylist.keyOf(id)
    }

    /** The preferred countries: those that have a position here. */
    data object PreferredCountries : OrderContainer {
        override fun encode() = PREFERRED_COUNTRIES
    }

    /** The categories of the movies, or those of the series, of every source together. */
    data class TitleCategories(val kind: TitleKind) : OrderContainer {
        override fun encode() = kind.categories
    }

    companion object {
        /** The container [encode] wrote, or `null` if [text] is none. */
        fun decode(text: String): OrderContainer? = read(OverlayPath.decode(text))?.takeIf { it.encode() == text }

        fun read(parts: List<String>): OrderContainer? = when (parts) {
            listOf(FAVOURITES) -> Favourites
            listOf(GROUPS) -> Groups
            listOf(PREFERRED_COUNTRIES) -> PreferredCountries
            else -> when {
                parts.size == 2 && parts[0] == PERSONAL_GROUP -> PersonalGroup(parts[1])
                parts.size == 1 -> TitleKind.entries.firstOrNull { it.categories == parts[0] }?.let(::TitleCategories)
                else -> ListItem.read(parts) as? OrderContainer
            }
        }
    }
}

/** A group QorveL makes from what it detected. A `null` code is the group of the channels where nothing was. */
sealed interface DetectedGroup : ListItem, OrderContainer

data class Channel(override val sourceId: String, override val key: String) : ProviderItem {
    override fun encode() = OverlayPath.encode(CHANNEL, sourceId, key)
}

data class ProviderGroup(override val sourceId: String, override val key: String) : ProviderItem, OrderContainer {
    override fun encode() = OverlayPath.encode(GROUP, sourceId, key)
}

/** A country, or a region ([io.github.zimbrel.qorvel.core.classify.DetectedPlace]). */
data class Country(val code: String?) : DetectedGroup {
    init {
        require(code != "") { "An empty country code" }
    }

    override fun encode() = OverlayPath.encode(COUNTRY, code.orEmpty())
}

data class Theme(val code: String?) : DetectedGroup {
    init {
        require(code != "") { "An empty theme code" }
    }

    override fun encode() = OverlayPath.encode(THEME, code.orEmpty())
}

/** A theme within a country, as the ranking by country then theme groups the channels. */
data class CountryTheme(val country: String?, val theme: String?) : DetectedGroup {
    init {
        require(country != "" && theme != "") { "An empty code" }
    }

    override fun encode() = OverlayPath.encode(COUNTRY_THEME, country.orEmpty(), theme.orEmpty())
}

/**
 * [item] in the list of source [sourceId] alone: hidden or placed there, or shown there though it is hidden in all of them when [isShown]. No list has it as an
 * item: whoever makes one takes what is of its source ([SourceParts]).
 */
data class InSource(val sourceId: String, val item: DetectedGroup, val isShown: Boolean = false) : ListItem {
    // The item is encoded already: the source comes after its type.
    override fun encode() = item.encode().let { (if (isShown) SHOWN_PREFIX else SOURCE_PREFIX) + it.substringBefore('/') + "/" + OverlayPath.encode(sourceId) + "/" + it.substringAfter('/') }
}

/** The catalogues whose categories and titles a profile arranges, each with what its identifiers start with. */
enum class TitleKind(internal val category: String, internal val categories: String, internal val meta: String, val title: String, internal val titleMeta: String) {
    MOVIES("movie_category", "movie_categories", "movie_category_meta", "movie", "movie_meta"),
    SERIES("series_category", "series_categories", "series_category_meta", "series", "series_meta"),
}

/** A category of the movies or of the series of a source. It has no part in the list of the channels, nor is it followed when it is renamed. */
data class TitleCategory(val kind: TitleKind, val sourceId: String, val key: String) : ListItem {
    override fun encode() = OverlayPath.encode(kind.category, sourceId, key)
}

/** A movie or a whole series of a source, by its stable key there. No channel: it has no part in their lists either. */
data class Title(val kind: TitleKind, val sourceId: String, val key: String) : ListItem {
    override fun encode() = OverlayPath.encode(kind.title, sourceId, key)
}

/** A group the user made, [id] being random. */
data class PersonalGroup(val id: String) : OrderContainer {
    override fun encode() = OverlayPath.encode(PERSONAL_GROUP, id)
}

/** A record of the overlay, known by its type, its scope and its target. */
sealed interface OverlayRecord {
    /** The only profile this record is of; `null` when it belongs to the household. */
    val profileId: String?

    fun encode(): String

    /** The corrections of a channel. */
    data class ChannelMeta(val channel: Channel) : OverlayRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(CHANNEL_META, channel.sourceId, channel.key)

        companion object {
            /** What the records of every channel of [sourceId] start with, and no other. */
            fun prefixOf(sourceId: String): String = OverlayPath.encode(CHANNEL_META, sourceId, "")
        }
    }

    /** The corrections of a delivered group. */
    data class GroupMeta(val group: ProviderGroup) : OverlayRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(GROUP_META, group.sourceId, group.key)
    }

    /** How the profile groups its lists. */
    data class Layout(override val profileId: String) : OverlayRecord {
        override fun encode() = OverlayPath.encode(LAYOUT, profileId)
    }

    /** The set of the items the profile hid. */
    data class Hidden(override val profileId: String) : OverlayRecord {
        override fun encode() = OverlayPath.encode(HIDDEN, profileId)
    }

    /** What is kept of a category that was hidden: its name, for when its source no longer has it. */
    data class CategoryMeta(val category: TitleCategory) : OverlayRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(category.kind.meta, category.sourceId, category.key)
    }

    /** The set of the categories of movies and of series the profile hid: apart from [Hidden], which the list of the channels is made from. */
    data class HiddenCategories(override val profileId: String) : OverlayRecord {
        override fun encode() = OverlayPath.encode(HIDDEN_CATEGORIES, profileId)
    }

    /** The positions the profile gave in [container], one field per item. */
    data class Order(override val profileId: String, val container: OrderContainer) : OverlayRecord {
        // The container is encoded already: its parts follow those of the record.
        override fun encode() = OverlayPath.encode(ORDER, profileId) + "/" + container.encode()
    }

    /** What the profile calls one of its groups, and the set of its channels. */
    data class PersonalGroupMeta(override val profileId: String, val group: PersonalGroup) : OverlayRecord {
        override fun encode() = groupsPrefix(profileId) + OverlayPath.encode(group.id)
    }

    /** The set of the favourite channels of the profile. */
    data class Favourites(override val profileId: String) : OverlayRecord {
        override fun encode() = OverlayPath.encode(FAVOURITES, profileId)
    }

    /** The set of the favourite movies and series of the profile: apart from [Favourites], which former versions read as channels. */
    data class TitleFavourites(override val profileId: String) : OverlayRecord {
        override fun encode() = OverlayPath.encode(TITLE_FAVOURITES, profileId)
    }

    /** A list the profile made of movies or of series, [id] being random: its fields, and the set of its titles. */
    data class TitlePlaylist(override val profileId: String, val id: String) : OverlayRecord {
        override fun encode() = titlePlaylistsPrefix(profileId) + OverlayPath.encode(id)
    }

    /** What is kept of a title that a profile chose: its name, for when its source no longer has it. */
    data class TitleMeta(val title: Title) : OverlayRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(title.kind.titleMeta, title.sourceId, title.key)
    }

    /**
     * What a parent answered of the sources of a child's profile, [childId]: [ChildSources]. It is of no source and of no profile for whoever deletes or merges one, and has no [profileId]
     * therefore: a source that is brought back is to be refused as it was.
     */
    data class ChildAnswers(val childId: String) : OverlayRecord {
        override val profileId get() = null

        override fun encode() = OverlayPath.encode(CHILD_SOURCES, childId)
    }

    /**
     * The set of what the household deleted, each by [elementOf]. Nothing is ever removed from it: an identifier never comes back, and
     * whatever another device still holds of it, or writes later, is to be refused.
     */
    sealed class Deletions(private val name: String) : OverlayRecord {
        override val profileId get() = null

        override fun encode() = name

        fun elementOf(id: String): String = OverlayPath.encode(id)

        fun idOf(element: String): String? = OverlayPath.decode(element).singleOrNull()?.takeIf { elementOf(it) == element }

        /** Which of these things a row is about: its record, and [key], its field or its element. */
        abstract fun namedIn(recordId: String, key: String): List<String>

        /** Those that take the row away with them. What tells what was merged into one outlives it: were it to come back, what a child may not see would be forgotten. */
        fun takingAway(recordId: String, key: String): List<String> = if (isMerge(recordId, key)) emptyList() else namedIn(recordId, key)

        private fun isMerge(recordId: String, key: String) =
            SharedRecord.mergedOf(key) != null && OverlayRecord.decode(recordId).let { it is SharedRecord.SourceTwins || it is SharedRecord.ProfileTwins }
    }

    data object DeletedSources : Deletions("deleted_sources") {
        override fun namedIn(recordId: String, key: String) = sourcesOf(recordId, key)
    }

    data object DeletedProfiles : Deletions("deleted_profiles") {
        override fun namedIn(recordId: String, key: String) = profilesOf(recordId, key)
    }

    companion object {
        /** The record [encode] named, or `null` if [text] is none, as that of a later version. */
        fun decode(text: String): OverlayRecord? {
            val parts = OverlayPath.decode(text)
            val record = when {
                text == DeletedSources.encode() -> DeletedSources
                text == DeletedProfiles.encode() -> DeletedProfiles
                parts.size == 2 -> ofProfile(parts[0], parts[1]) ?: SharedRecord.read(parts)
                parts.size < 2 -> null
                parts[0] == ORDER -> OrderContainer.read(parts.drop(2))?.let { Order(parts[1], it) }
                parts.size > 3 -> SharedRecord.read(parts)
                else -> when (parts[0]) {
                    CHANNEL_META -> ChannelMeta(Channel(parts[1], parts[2]))
                    GROUP_META -> GroupMeta(ProviderGroup(parts[1], parts[2]))
                    PERSONAL_GROUP -> PersonalGroupMeta(parts[1], PersonalGroup(parts[2]))
                    TITLE_PLAYLIST -> TitlePlaylist(parts[1], parts[2])
                    else -> TitleKind.entries.firstNotNullOfOrNull { kind ->
                        when (parts[0]) {
                            kind.meta -> CategoryMeta(TitleCategory(kind, parts[1], parts[2]))
                            kind.titleMeta -> TitleMeta(Title(kind, parts[1], parts[2]))
                            else -> null
                        }
                    } ?: SharedRecord.read(parts)
                }
            }
            return record?.takeIf { it.encode() == text }
        }

        private fun ofProfile(type: String, profileId: String): OverlayRecord? = when (type) {
            LAYOUT -> Layout(profileId)
            HIDDEN -> Hidden(profileId)
            HIDDEN_CATEGORIES -> HiddenCategories(profileId)
            FAVOURITES -> Favourites(profileId)
            TITLE_FAVOURITES -> TitleFavourites(profileId)
            CHILD_SOURCES -> ChildAnswers(profileId)
            else -> null
        }

        /** What the identifiers of the personal groups of [profileId] start with, and no other does. */
        fun groupsPrefix(profileId: String): String = OverlayPath.encode(PERSONAL_GROUP, profileId, "")

        /** As [groupsPrefix], for the lists of titles that [profileId] made. */
        fun titlePlaylistsPrefix(profileId: String): String = OverlayPath.encode(TITLE_PLAYLIST, profileId, "")

        /** As [groupsPrefix], for the orders of [profileId]. */
        fun ordersPrefix(profileId: String): String = OverlayPath.encode(ORDER, profileId, "")

        /** As [groupsPrefix], for the names of the titles of [kind] of [sourceId], or of every source. */
        fun titleNamesPrefix(kind: TitleKind, sourceId: String? = null): String =
            if (sourceId == null) OverlayPath.encode(kind.titleMeta, "") else OverlayPath.encode(kind.titleMeta, sourceId, "")

        /** What those of the corrections of the channels start with. */
        val CHANNELS_PREFIX: String = OverlayPath.encode(CHANNEL_META, "")

        /** As [groupsPrefix], for the corrections of the channels, then for those of the groups. */
        val CORRECTIONS_PREFIXES = listOf(CHANNELS_PREFIX, OverlayPath.encode(GROUP_META, ""))
    }
}

/**
 * The sources a row is about: that of its record, and that of [key], its field or its element, or the channel the field says is another one, or the source that the field is
 * the value of.
 */
fun sourcesOf(recordId: String, key: String): List<String> {
    val record = OverlayRecord.decode(recordId)
    val ofRecord = when (record) {
        is SharedRecord.Device -> return DeviceField.decode(key)?.sources.orEmpty()
        is OverlayRecord.ChannelMeta -> record.channel.sourceId
        is OverlayRecord.GroupMeta -> record.group.sourceId
        is OverlayRecord.CategoryMeta -> record.category.sourceId
        is OverlayRecord.TitleMeta -> record.title.sourceId
        is OverlayRecord.Order -> (record.container as? ProviderItem)?.sourceId
        is SharedRecord -> record.sourceId
        else -> null
    }
    val ofKey = when (val item = ListItem.decode(key) ?: apartFrom(key)) {
        is ProviderItem -> item.sourceId
        is TitleCategory -> item.sourceId
        is Title -> item.sourceId
        is InSource -> item.sourceId
        else -> record?.let { SourceField.of(it, key) }?.sourceId
    }
    return listOfNotNull(ofRecord, ofKey)
}

/** The channel that [field], of the record of another one, says is not that one; null for any other field. */
fun apartFrom(field: String): Channel? = if (field.startsWith(APART_PREFIX)) ListItem.decode(field.removePrefix(APART_PREFIX)) as? Channel else null

/** The profiles a row is about, as [sourcesOf]: the one its record is of, or describes, or that of [key] in the record of a device. */
fun profilesOf(recordId: String, key: String): List<String> = when (val record = OverlayRecord.decode(recordId)) {
    is SharedRecord.Device -> DeviceField.decode(key)?.profiles.orEmpty()
    else -> listOfNotNull(profileOf(record))
}

/** The profile a record goes with: the one it is of, or the one it describes. */
fun profileOf(recordId: String): String? = profileOf(OverlayRecord.decode(recordId))

private fun profileOf(record: OverlayRecord?): String? = if (record is SharedRecord.Profile) record.id else record?.profileId

/** What the field that tells a channel from another one starts with; the other one follows. */
const val APART_PREFIX = "apart/"

private const val CHANNEL = "channel"
private const val GROUP = "group"
private const val PERSONAL_GROUP = "personal_group"
private const val TITLE_FAVOURITES = "title_favorites"
private const val TITLE_PLAYLIST = "title_playlist"
private const val SOURCE_PREFIX = "source_"
private const val SHOWN_PREFIX = "shown_"
private const val COUNTRY = "country"
private const val THEME = "theme"
private const val COUNTRY_THEME = "country_theme"
private const val FAVOURITES = "favorites"
private const val GROUPS = "groups"
private const val PREFERRED_COUNTRIES = "preferred_countries"
private const val RECENT = "recent"
private const val CHANNEL_META = "channel_meta"
private const val GROUP_META = "group_meta"
private const val LAYOUT = "layout"
private const val HIDDEN = "hidden"
internal const val CHILD_SOURCES = "child_sources"
private const val HIDDEN_CATEGORIES = "hidden_categories"
private const val ORDER = "order"
