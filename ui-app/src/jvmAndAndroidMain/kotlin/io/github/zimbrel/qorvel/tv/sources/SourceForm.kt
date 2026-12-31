package io.github.zimbrel.qorvel.tv.sources

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.sources.SourceEntry

/**
 * The fields of the three source types; [secret] ones go to the vault and are only readable while typed. Those of no [type]
 * are asked for every type, under the others, when a source is added.
 */
enum class SourceField(val type: SourceType?, val secret: Boolean) {
    LIST_URL(SourceType.M3U, secret = true),
    SERVER(SourceType.XTREAM, secret = false),
    USERNAME(SourceType.XTREAM, secret = true),
    PASSWORD(SourceType.XTREAM, secret = true),
    PORTAL(SourceType.STALKER, secret = false),
    MAC(SourceType.STALKER, secret = true),
    SERIAL_NUMBER(SourceType.STALKER, secret = true),

    /** What the sources are shown as; the host of the address until the user types another. */
    NAME(null, secret = false),
}

/**
 * What the user types, kept in memory only: never in the saved state of the activity, which the system
 * stores. With [renewed], a saved source whose secrets are asked again: its type is set, its address known, unless it [isMoved]
 * to another server, which is then asked too.
 */
class SourceForm(type: SourceType = SourceType.M3U, val renewed: SavedSource? = null, val isMoved: Boolean = false) {
    var type: SourceType by mutableStateOf(type)

    private val texts = SourceField.entries.associateWith { TextFieldState() }

    val fields: List<SourceField>
        get() = SourceField.entries.filter { field ->
            if (renewed == null) field.type == type || field.type == null else field.type == type && (isMoved || field.secret)
        }

    operator fun get(field: SourceField): TextFieldState = texts.getValue(field)

    /** The host last proposed as the name: while the name is still it, the user did not give one. */
    private var proposedName = ""

    /** Shows [host], that of the address typed, as the name, unless the user typed another. */
    fun followAddress(host: String?) {
        val name = this[SourceField.NAME]
        if (name.text.contentEquals(proposedName)) name.setTextAndPlaceCursorAtEnd(host.orEmpty())
        proposedName = host.orEmpty()
    }

    /** The name the user gave, as typed; null while it is the one proposed, the source then taking the host it is stored at. */
    fun name(): String? = this[SourceField.NAME].text.toString().takeUnless { it == proposedName }

    private var isTypeChosen = false

    /** The field that the remote is in. */
    private var focused: SourceField? = null

    /** Someone is at the form, even with nothing typed yet. */
    val isInUse: Boolean get() = isTypeChosen || focused != null

    fun choose(type: SourceType) {
        this.type = type
        isTypeChosen = true
    }

    fun onFocus(field: SourceField, isIn: Boolean) {
        if (isIn) focused = field else if (focused == field) focused = null
    }

    /** Whether nothing was typed yet. */
    val isBlank: Boolean get() = texts.values.all { it.text.isEmpty() }

    /** Whether [field] must be hidden once typed: an address may carry credentials, a pasted link's above all. */
    fun hides(field: SourceField): Boolean {
        val text = this[field].text
        // A name is no address: its '?' or '@' is the user's.
        return field.secret || field.type != null && text.any { it == '?' || it == '@' } ||
            fields.any { it.secret && this[it].text.isNotBlank() && text.contains(this[it].text.trim()) }
    }

    fun entry(): SourceEntry {
        fun text(field: SourceField) = this[field].text.toString()
        return when (type) {
            SourceType.M3U -> SourceEntry.M3u(text(SourceField.LIST_URL))
            SourceType.XTREAM -> SourceEntry.Xtream(text(SourceField.SERVER), text(SourceField.USERNAME), text(SourceField.PASSWORD))
            SourceType.STALKER -> SourceEntry.Stalker(text(SourceField.PORTAL), text(SourceField.MAC), text(SourceField.SERIAL_NUMBER))
        }
    }
}
