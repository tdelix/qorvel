package io.github.zimbrel.qorvel.tv

/**
 * Release build: the launch activity is exported, so no extra sent by another app is read.
 * The debug source set has the version that accepts the `m3u` extra.
 */
internal object LaunchExtras {
    @Suppress("UNUSED_PARAMETER")
    fun initialAddress(readStringExtra: (String) -> String?): String = ""
}
