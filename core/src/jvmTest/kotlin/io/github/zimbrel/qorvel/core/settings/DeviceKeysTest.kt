package io.github.zimbrel.qorvel.core.settings

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The keys of `device_setting`, read in the sources: whatever is kept there is a setting, or the state of the device that no other is told of. */
class DeviceKeysTest {
    @Test
    fun everyKeyWrittenIsClassedInTheRegistry() {
        val keys = filesOf("src").flatMap { CONSTANT.findAll(it).map { found -> found.groupValues[1] } }.toSet() - NO_KEYS +
            listOf("../app-tv/src/main", "../ui-app/src").flatMap(::filesOf).flatMap { NAMED_KEY.findAll(it).map { found -> found.groupValues[1] } }
        // What reads them still finds them.
        assertTrue(keys.containsAll(listOf("idle_stop_hours", "engine", "device_id", "movies_read", "last_playlist", "vault_later_key", "backup_folder")), "$keys")

        val classed = SettingRegistry.ALL.settings.map { it.key } + SettingRegistry.DEVICE_STATE
        assertEquals(emptySet(), keys - classed.toSet())
    }

    /** The texts of the sources under [folder] that have to do with these keys. */
    private fun filesOf(folder: String): List<String> = File(folder).walk()
        .filter { it.extension == "kt" && "Test" !in it.path }.map { it.readText() }.filter { ABOUT_KEYS.containsMatchIn(it) }.toList()

    private companion object {
        val ABOUT_KEYS = Regex("[dD]eviceSetting|fun readKey")

        /** A constant, or what a function gives: a key, alone or before what it is about. */
        val CONSTANT = Regex("""(?:\b[A-Z_]+|\)|\): String) = "([a-z][a-z_]*)[:.]?(?:\$\w+)?"""")
        val NAMED_KEY = Regex("""\b[A-Z_]*KEY = "([a-z_]+)[:.]?"""")

        /** What those files write beside the keys. */
        val NO_KEYS = setOf("false", "true", "on", "full", "light", "general", "part", "text", "integer", "expired", "movies", "series")
    }
}
