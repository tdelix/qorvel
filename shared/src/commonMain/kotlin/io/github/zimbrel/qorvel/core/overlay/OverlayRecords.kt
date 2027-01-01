package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode

// What the records hold, read from their fields. A field never written, cleared, or holding what this version does not
// know (written by a later one) reads as null: the provider's value, or the default, applies.

/**
 * [item] with what the provider calls it: every gesture keeps it, so that the record still reads once the item is gone.
 *
 * @property isLogoKnown false for a logo that cannot be read now: what an earlier gesture kept of it stays.
 */
data class Delivered<out T : ProviderItem>(val item: T, val name: String, val logoUrl: String? = null, val isLogoKnown: Boolean = true) {
    // No address in a log.
    override fun toString() = "Delivered(item=$item, name=$name)"
}

/** A channel of a guide: neither part means anything without the other. */
data class GuideChannel(val guideId: String, val xmltvId: String)

/** A correction of a channel; `null` goes back to what the provider delivers or QorveL detected. */
sealed interface ChannelCorrection {
    data class Logo(val url: String?) : ChannelCorrection {
        override fun toString() = "Logo"
    }

    data class Guide(val channel: GuideChannel?) : ChannelCorrection
}

/** A correction a delivered group takes, as a channel does. */
sealed interface GroupCorrection : ChannelCorrection {
    data class Name(val name: String?) : GroupCorrection {
        init {
            require(name == null || name.isNotBlank()) { "An empty name" }
        }
    }

    /** [code] as in `Country.code`. */
    data class InCountry(val code: String?) : GroupCorrection

    data class WithTheme(val code: String?) : GroupCorrection
}

/** The corrections of a channel, common to the household. [deliveredName] alone is no correction. */
data class ChannelCorrections(
    val name: String?,
    val logoUrl: String?,
    val country: String?,
    val theme: String?,
    val guide: GuideChannel?,
    val deliveredName: String?,
    val deliveredLogoUrl: String?,
    /** Whether the user took the channel out of the line of its other qualities, to have its own. */
    val isAlone: Boolean = false,
) {
    override fun toString() = "ChannelCorrections(name=$name, country=$country, theme=$theme, guide=$guide, deliveredName=$deliveredName, isAlone=$isAlone)"

    companion object {
        fun of(fields: Map<String, OverlayField>) = ChannelCorrections(
            name = fields.text(NAME),
            logoUrl = fields.text(LOGO),
            country = fields.text(COUNTRY),
            theme = fields.text(THEME),
            guide = fields.text(GUIDE_ID)?.let { guideId -> fields.text(XMLTV_ID)?.let { GuideChannel(guideId, it) } },
            deliveredName = fields.text(DELIVERED_NAME),
            deliveredLogoUrl = fields.text(DELIVERED_LOGO),
            isAlone = fields[VARIANT_ALONE]?.value == OverlayValue.Integer(1),
        )
    }
}

/** The corrections of a delivered group, as [ChannelCorrections]. */
data class GroupCorrections(val name: String?, val country: String?, val theme: String?, val deliveredName: String?) {
    companion object {
        fun of(fields: Map<String, OverlayField>) =
            GroupCorrections(fields.text(NAME), fields.text(COUNTRY), fields.text(THEME), fields.text(DELIVERED_NAME))
    }
}

/**
 * How a profile groups its lists; `null` until it chose. [groupsVariants]: whether the qualities of a channel are one line, as they are by
 * default; [simplifiesNames]: whether the lists show the names without their country prefix nor their quality marks, as they do by default;
 * [showsNumbers]: whether the screens show the numbers of the channels, which they do not by default; a channel has its own either way.
 */
data class ListLayout(
    val ranking: ChannelRanking?,
    val groupMode: GroupMode?,
    val groupsVariants: Boolean = true,
    val simplifiesNames: Boolean = true,
    val showsNumbers: Boolean = false,
) {
    companion object {
        fun of(fields: Map<String, OverlayField>) = ListLayout(
            ranking = fields.text(RANKING)?.let { code -> ChannelRanking.entries.firstOrNull { it.code == code } },
            groupMode = fields.text(GROUP_MODE)?.let { code -> GroupMode.entries.firstOrNull { it.code == code } },
            groupsVariants = fields[GROUP_VARIANTS]?.value != OverlayValue.Integer(0),
            simplifiesNames = fields[SIMPLE_NAMES]?.value != OverlayValue.Integer(0),
            showsNumbers = fields[SHOW_NUMBERS].showsNumbers(),
        )
    }
}

/** A group the user made. [position] is `null` only if it cannot be read. */
data class PersonalGroupState(val name: String, val position: OrderPosition?, val hidden: Boolean) {
    companion object {
        /** `null` when the group was deleted: it is there as long as it has a name. */
        fun of(fields: Map<String, OverlayField>): PersonalGroupState? = fields.text(NAME)?.let { name ->
            PersonalGroupState(name, fields[POSITION]?.position(), hidden = fields[IS_HIDDEN]?.value == OverlayValue.Integer(1))
        }
    }
}

/** The positions of an [OverlayRecord.Order], those of one source alone left out ([SourceParts]). Two items may share one after two devices moved them: the caller then compares the items. */
fun positionsOf(fields: Map<String, OverlayField>): Map<ListItem, OrderPosition> = buildMap {
    fields.forEach { (field, value) -> ListItem.decode(field)?.takeUnless { it is InSource }?.let { item -> value.position()?.let { put(item, it) } } }
}

fun ChannelCorrection.fields(): Map<String, OverlayValue> = when (this) {
    is ChannelCorrection.Logo -> mapOf(LOGO to url.orCleared())
    is ChannelCorrection.Guide -> mapOf(GUIDE_ID to channel?.guideId.orCleared(), XMLTV_ID to channel?.xmltvId.orCleared())
    is GroupCorrection.Name -> mapOf(NAME to name.orCleared())
    is GroupCorrection.InCountry -> mapOf(COUNTRY to code.orCleared())
    is GroupCorrection.WithTheme -> mapOf(THEME to code.orCleared())
}

/** The record of this item in the household, and what it keeps of its delivery. */
fun Delivered<*>.summary(): Pair<OverlayRecord, Map<String, OverlayValue>> {
    val name = mapOf(DELIVERED_NAME to OverlayValue.Text(name))
    return when (val item = item) {
        is Channel -> OverlayRecord.ChannelMeta(item) to if (isLogoKnown) name + (DELIVERED_LOGO to logoUrl.orCleared()) else name
        is ProviderGroup -> OverlayRecord.GroupMeta(item) to name
    }
}

fun String?.orCleared(): OverlayValue = if (this == null) OverlayValue.Cleared else OverlayValue.Text(this)

internal fun Map<String, OverlayField>.text(field: String): String? = (get(field)?.value as? OverlayValue.Text)?.value

/** Whether a profile chose to see the numbers of the channels: hidden until it did. */
fun OverlayField?.showsNumbers(): Boolean = this?.value == OverlayValue.Integer(1)

fun OverlayField.position(): OrderPosition? =
    (value as? OverlayValue.Text)?.value?.takeIf(FractionalIndex::isValid)?.let { OrderPosition(it, hlc.deviceId) }

/** The field [name] of a record as the list of source [sourceId] alone has it. */
data class SourceField(val name: String, val sourceId: String) {
    fun encode(): String = OverlayPath.encode(name, sourceId)

    companion object {
        private val OF_LAYOUT = setOf(RANKING, GROUP_MODE)
        private val OF_GROUP = setOf(NAME, POSITION, SHOWN_IN)

        /** What the [field] of [record] is, null for one of every source. */
        fun of(record: OverlayRecord, field: String): SourceField? {
            val names = when (record) {
                is OverlayRecord.Layout -> OF_LAYOUT
                is OverlayRecord.PersonalGroupMeta -> OF_GROUP
                else -> return null
            }
            val parts = OverlayPath.decode(field)
            return if (parts.size == 2 && parts[0] in names) SourceField(parts[0], parts[1]).takeIf { it.encode() == field } else null
        }
    }
}

const val NAME = "name"
const val POSITION = "position"
const val IS_HIDDEN = "hidden"
/** Of a source only: 1 has a group in its list without any channel of it, 0 takes it out. */
const val SHOWN_IN = "shown_in"
const val RANKING = "ranking"
const val GROUP_MODE = "group_mode"
const val LOGO = "logo"
const val GROUP_VARIANTS = "group_variants"
const val SIMPLE_NAMES = "simple_names"
const val SHOW_NUMBERS = "show_numbers"
const val VARIANT_ALONE = "variant_alone"
private const val COUNTRY = "country"
private const val THEME = "theme"
const val GUIDE_ID = "epg_source_id"
private const val XMLTV_ID = "xmltv_id"
const val DELIVERED_NAME = "delivered_name"
private const val DELIVERED_LOGO = "delivered_logo"

/**
 * What may hold credentials, whatever the record, beside the fields that start with [SECRET_PREFIX]: the rows of these fields are encrypted (`OverlaySecrets`), and nothing prints them. The names of
 * [SOURCE_SECRETS] are no fields of a source, but one that comes as such is not to be written in clear.
 */
val SECRET_FIELDS = setOf(LOGO, DELIVERED_LOGO, SOURCE_ACCESS, GUIDE_URL, PIN_HASH, PIN_SALT, ATTACHMENT_KEY) + SOURCE_SECRETS

/** What the name of a field that holds a credential starts with, in a record of any type: those that do not know it encrypt it all the same. */
const val SECRET_PREFIX = "secret/"

/** Whether the value of [field] is never to be kept in clear, whatever its record. */
fun isSecretField(field: String): Boolean = field in SECRET_FIELDS || field.startsWith(SECRET_PREFIX)

/** All that a correction writes. */
val CORRECTION_FIELDS = setOf(NAME, LOGO, COUNTRY, THEME, GUIDE_ID, XMLTV_ID)

/** The corrections that take a channel to another group. */
val PLACE_FIELDS = setOf(COUNTRY, THEME)

/** Those of the guide the user chose. */
val GUIDE_FIELDS = setOf(GUIDE_ID, XMLTV_ID)
