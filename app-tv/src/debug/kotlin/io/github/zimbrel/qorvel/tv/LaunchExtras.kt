package io.github.zimbrel.qorvel.tv

/**
 * Debug build: the launch activity may receive a playlist address through the `m3u` extra, so a
 * list can be opened without typing on a remote:
 * `adb shell am start -n io.github.zimbrel.qorvel/io.github.zimbrel.qorvel.tv.MainActivity --es m3u <address>`
 *
 * The release source set has its own version of this object, which ignores the extra.
 */
internal object LaunchExtras {
    const val EXTRA_M3U = "m3u"

    fun initialAddress(readStringExtra: (String) -> String?): String =
        readStringExtra(EXTRA_M3U).orEmpty()
}
