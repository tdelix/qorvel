package io.github.zimbrel.qorvel.tv.player.libvlc

/**
 * Loads the native code of libVLC, with [load], before libVLC does: on a device that cannot load it, libVLC would end the app. Loaded
 * twice, a library is loaded once.
 *
 * @throws IllegalStateException when one of them cannot be loaded.
 */
internal fun loadNativeLibraries(load: (String) -> Unit = System::loadLibrary) {
    for (library in listOf("c++_shared", "vlc", "vlcjni")) {
        try {
            load(library)
        } catch (e: UnsatisfiedLinkError) {
            throw IllegalStateException("$library not loaded", e)
        }
    }
}
