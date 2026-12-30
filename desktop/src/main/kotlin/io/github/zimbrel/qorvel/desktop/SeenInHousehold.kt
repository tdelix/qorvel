package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.core.vault.DeviceDescription

/** What the other devices of the household see of this computer: its name on its network, where the system gives it, and the system it runs. */
internal fun seenInHousehold(
    name: (String) -> String? = System::getenv,
    hostname: () -> String? = { runCatching { java.io.File("/etc/hostname").readText() }.getOrNull() },
    system: String = System.getProperty("os.name").orEmpty(),
): DeviceDescription {
    val platform = when {
        system.startsWith("Windows", ignoreCase = true) -> "windows"
        system.startsWith("Mac", ignoreCase = true) -> "macos"
        else -> "linux"
    }
    // Asked of no resolver: that could wait for a network.
    return DeviceDescription(sequenceOf(name("COMPUTERNAME"), name("HOSTNAME"), hostname()).firstNotNullOfOrNull { it?.trim()?.ifEmpty { null } } ?: "PC", platform)
}
