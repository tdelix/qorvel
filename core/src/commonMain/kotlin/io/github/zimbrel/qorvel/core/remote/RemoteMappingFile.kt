package io.github.zimbrel.qorvel.core.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The outcome of reading a mapping file. */
sealed interface MappingImport {
    /** [dropped] lists the overrides [RemoteMappingFile.restore] left out because the guard protects them. */
    data class Accepted(val mapping: RemoteMapping, val dropped: List<KeyBinding> = emptyList()) : MappingImport

    data class Refused(val error: MappingFileError) : MappingImport
}

/**
 * Why a mapping file was refused. Typed, with the value at fault, so the app words it from its
 * resources: core holds no text meant for the screen.
 */
sealed interface MappingFileError {
    /** Not JSON, or not the shape of a mapping file. */
    data class Malformed(val detail: String) : MappingFileError

    data class UnsupportedFormat(val format: Int) : MappingFileError

    /** [field] is `context`, `gesture` or `action`; [value] is what the file holds. */
    data class UnknownName(val field: String, val value: String) : MappingFileError

    /** Two entries for the same key; [contextId] is null for the global setting. */
    data class Duplicate(val contextId: String?, val keyCode: Int, val gesture: Gesture) : MappingFileError

    /** An override [NavigationGuard] refuses. */
    data class Protected(val binding: KeyBinding) : MappingFileError
}

/**
 * Export and import of the remote mapping as a JSON file: overrides and global
 * setting, contexts by [RemoteContext.id], gestures and actions by enum name. A ready-made profile
 * uses the same format, plus `profile` and `toSurvey`, which [encode] never writes.
 */
object RemoteMappingFile {
    const val FORMAT = 1

    private val json = Json { prettyPrint = true }

    fun encode(mapping: RemoteMapping): String = json.encodeToString(
        MappingDocument.serializer(),
        MappingDocument(
            format = FORMAT,
            overrides = mapping.overrides.map { (binding, action) ->
                OverrideEntry(binding.context.id, binding.keyCode, binding.gesture.name, action.name)
            },
            global = mapping.global.map { (press, action) -> GlobalEntry(press.keyCode, press.gesture.name, action.name) },
        ),
    )

    /**
     * Reads a file the user chose: any override the guard refuses refuses the whole file, but for a long Back, free in files written
     * before it was the way back to live and out of the app: it is left out, the rest comes in.
     */
    fun decode(text: String): MappingImport = read(ParsedDocument.of(text), dropProtected = false)

    /**
     * Reads the mapping this device stored: overrides the guard protects now (it may have widened
     * since they were saved) are dropped and reported, never passed to the throwing constructor.
     */
    fun restore(text: String): MappingImport = read(ParsedDocument.of(text), dropProtected = true)

    internal fun read(parsed: ParsedDocument, dropProtected: Boolean): MappingImport {
        val error = parsed.error
        if (error != null) return MappingImport.Refused(error)
        val (allowed, protected) = parsed.overrides.entries.partition { NavigationGuard.allows(it.key) }
        val refused = protected.firstOrNull { !dropProtected && !it.key.isLongBack }
        if (refused != null) return MappingImport.Refused(MappingFileError.Protected(refused.key))
        return MappingImport.Accepted(
            RemoteMapping(allowed.associate { it.key to it.value }, parsed.global),
            dropped = protected.map { it.key },
        )
    }
}

private val KeyBinding.isLongBack get() = keyCode == RemoteKeys.BACK && gesture == Gesture.LONG

/** A mapping file read and checked, before the guard: either [error] or the tables. */
internal class ParsedDocument private constructor(
    val error: MappingFileError?,
    val overrides: Map<KeyBinding, RemoteAction> = emptyMap(),
    val global: Map<KeyPress, RemoteAction> = emptyMap(),
    val profile: String? = null,
    val toSurvey: List<String> = emptyList(),
) {
    private class Invalid(val error: MappingFileError) : Exception()

    companion object {
        private val json = Json

        fun of(text: String): ParsedDocument {
            val document = try {
                // The format first: a later format may add or rename fields this one would call malformed.
                val format = json.parseToJsonElement(text).jsonObject["format"]?.jsonPrimitive?.intOrNull
                if (format != null && format != RemoteMappingFile.FORMAT) {
                    return ParsedDocument(MappingFileError.UnsupportedFormat(format))
                }
                json.decodeFromString(MappingDocument.serializer(), text)
            } catch (e: SerializationException) {
                return ParsedDocument(MappingFileError.Malformed(e.message.orEmpty()))
            } catch (e: IllegalArgumentException) {
                return ParsedDocument(MappingFileError.Malformed(e.message.orEmpty()))
            }
            return try {
                ParsedDocument(
                    error = null,
                    overrides = document.overrides.associateUnique(
                        key = { KeyBinding(context(it.context), it.key, gesture(it.gesture)) },
                        duplicate = { MappingFileError.Duplicate(it.context.id, it.keyCode, it.gesture) },
                        value = { action(it.action) },
                    ),
                    global = document.global.associateUnique(
                        key = { KeyPress(it.key, gesture(it.gesture)) },
                        duplicate = { MappingFileError.Duplicate(null, it.keyCode, it.gesture) },
                        value = { action(it.action) },
                    ),
                    profile = document.profile,
                    toSurvey = document.toSurvey,
                )
            } catch (e: Invalid) {
                ParsedDocument(e.error)
            }
        }

        private fun <E, K> List<E>.associateUnique(
            key: (E) -> K,
            duplicate: (K) -> MappingFileError,
            value: (E) -> RemoteAction,
        ): Map<K, RemoteAction> = buildMap {
            for (entry in this@associateUnique) {
                val k = key(entry)
                if (put(k, value(entry)) != null) throw Invalid(duplicate(k))
            }
        }

        private fun context(id: String) =
            RemoteContext.entries.firstOrNull { it.id == id } ?: throw Invalid(MappingFileError.UnknownName("context", id))

        private fun gesture(name: String) =
            Gesture.entries.firstOrNull { it.name == name } ?: throw Invalid(MappingFileError.UnknownName("gesture", name))

        /** Names of actions that no longer exist, read as the one that took their place: the guide moves by group, not by country. */
        private val RENAMED = mapOf("NEXT_COUNTRY" to RemoteAction.NEXT_GROUP, "PREVIOUS_COUNTRY" to RemoteAction.PREVIOUS_GROUP)

        private fun action(name: String) =
            RENAMED[name] ?: RemoteAction.entries.firstOrNull { it.name == name } ?: throw Invalid(MappingFileError.UnknownName("action", name))
    }
}

@Serializable
private data class MappingDocument(
    val format: Int,
    val profile: String? = null,
    val overrides: List<OverrideEntry> = emptyList(),
    val global: List<GlobalEntry> = emptyList(),
    val toSurvey: List<String> = emptyList(),
)

@Serializable
private data class OverrideEntry(
    val context: String,
    val key: Int,
    val gesture: String,
    val action: String,
)

@Serializable
private data class GlobalEntry(
    val key: Int,
    val gesture: String,
    val action: String,
)
