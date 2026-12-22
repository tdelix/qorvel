package io.github.zimbrel.qorvel.core.classify

/** Absolute: the names of classes may change under shrinking, not the path of a resource. */
private const val DIRECTORY = "/qorvel/channel-database/"

internal actual fun readBundledChannelDatabase(file: String): String {
    val stream = ChannelDatabase::class.java.getResourceAsStream(DIRECTORY + file)
        ?: throw DictionaryException("$file: not bundled")
    return stream.use { it.readBytes().decodeToString() }
}
