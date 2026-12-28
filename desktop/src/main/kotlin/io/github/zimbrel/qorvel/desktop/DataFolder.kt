package io.github.zimbrel.qorvel.desktop

import java.nio.file.Path
import java.nio.file.Paths

/** The folder of the user's data, per system: the database, the key, the size of the window. Created when it is first needed. */
object DataFolder {
    private const val NAME = "QorveL"

    /**
     * Where the data of the user [os] named lives: Windows keeps it in `%APPDATA%`, macOS in `Library/Application Support`, the others in
     * `$XDG_DATA_HOME` or `~/.local/share`. [env] reads the environment, [home] is the home folder.
     */
    fun of(os: String, home: Path, env: (String) -> String? = System::getenv): Path = when {
        os.startsWith("Windows", ignoreCase = true) -> (env("APPDATA")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) } ?: home.resolve("AppData/Roaming")).resolve(NAME)
        os.startsWith("Mac", ignoreCase = true) -> home.resolve("Library/Application Support").resolve(NAME)
        else -> (env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() && Paths.get(it).isAbsolute }?.let { Paths.get(it) } ?: home.resolve(".local/share")).resolve("qorvel")
    }

    /** That of this system and this user. */
    fun current(): Path = of(System.getProperty("os.name").orEmpty(), Paths.get(System.getProperty("user.home")))
}
