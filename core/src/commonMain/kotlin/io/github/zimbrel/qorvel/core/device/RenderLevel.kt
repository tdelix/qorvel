package io.github.zimbrel.qorvel.core.device

/** How much decoration and load the interface carries on this device. */
enum class RenderLevel(val code: String) {
    LIGHT("light"),
    STANDARD("standard"),
    RICH("rich"),
    ;

    companion object {
        /** The level stored under [code], or null for a value no version wrote. */
        fun fromCode(code: String): RenderLevel? = entries.firstOrNull { it.code == code }
    }
}

/** The manual render setting: [AUTOMATIC] (default) follows the measured level, the others force one. */
enum class RenderSetting(val code: String, val forced: RenderLevel?) {
    AUTOMATIC("auto", null),
    LIGHT("light", RenderLevel.LIGHT),
    STANDARD("standard", RenderLevel.STANDARD),
    RICH("rich", RenderLevel.RICH),
    ;

    companion object {
        /** The setting stored under [code], or null for a value no version wrote. */
        fun fromCode(code: String): RenderSetting? = entries.firstOrNull { it.code == code }
    }
}
