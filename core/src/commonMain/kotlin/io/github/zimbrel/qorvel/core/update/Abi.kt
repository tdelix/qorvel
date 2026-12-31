package io.github.zimbrel.qorvel.core.update

/**
 * ABI of an APK, as its last `versionCode` digit tells it, so that an update finds its APK:
 * version number × 10 + [digit]. [id] is the name used by the manifest, an Android ABI name or `universal`.
 */
enum class Abi(val digit: Int, val id: String) {
    UNIVERSAL(0, "universal"),
    ARMEABI_V7A(1, "armeabi-v7a"),
    ARM64_V8A(2, "arm64-v8a"),

    /** The benchmark APK: built, never published. */
    X86(9, "x86"),
    ;

    companion object {
        /** The ABI an APK of this [versionCode] was built for, or null for a digit no APK uses. */
        fun ofVersionCode(versionCode: Int): Abi? = entries.firstOrNull { it.digit == versionCode % 10 }
    }
}
