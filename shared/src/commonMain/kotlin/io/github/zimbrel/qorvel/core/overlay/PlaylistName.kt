package io.github.zimbrel.qorvel.core.overlay

/** What a list made by a profile may be called, for whoever types its name. What another device wrote is read as it is. */
object PlaylistName {
    /** What a line of the menus shows without cutting it. */
    const val MAX_LENGTH = 40

    enum class Refusal { EMPTY, TOO_LONG, TAKEN }

    /** [typed] as it is kept: without the spaces around it, nor two of them in a row. */
    fun of(typed: String): String = typed.trim().replace(SPACES, " ")

    /** Why a list cannot be called [name], as [of] gives it, null when it can. [others] are the names of the other lists of the profile. */
    fun refusal(name: String, others: Collection<String>): Refusal? = when {
        name.isEmpty() -> Refusal.EMPTY
        name.length > MAX_LENGTH -> Refusal.TOO_LONG
        others.any { it.equals(name, ignoreCase = true) } -> Refusal.TAKEN
        else -> null
    }

    private val SPACES = Regex("\\s+")
}
