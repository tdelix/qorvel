package io.github.zimbrel.qorvel.core.remote

/**
 * A ready-made remote profile: a starting mapping for one remote. [keysToSurvey] names the
 * keys whose code is not known yet (Formuler): they stay unbound until measured on a device.
 */
data class RemoteProfile(val id: String, val mapping: RemoteMapping, val keysToSurvey: List<String>)

/** The profiles compiled into core from `core/remote-profiles` (generated sources). */
object RemoteProfiles {

    /** Read through the strict path of an import: a profile the guard refuses fails the build's tests. */
    val all: List<RemoteProfile> by lazy {
        BundledRemoteProfileSources.files.map { (name, text) ->
            val parsed = ParsedDocument.of(text)
            val mapping = when (val result = RemoteMappingFile.read(parsed, dropProtected = false)) {
                is MappingImport.Accepted -> result.mapping
                is MappingImport.Refused -> error("$name: ${result.error}")
            }
            RemoteProfile(checkNotNull(parsed.profile) { "$name: no profile id" }, mapping, parsed.toSurvey)
        }
    }
}
