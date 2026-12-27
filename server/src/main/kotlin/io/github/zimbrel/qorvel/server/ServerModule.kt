package io.github.zimbrel.qorvel.server

/** A part of the server that can be switched on. */
enum class ServerModule(val id: String) {
    /** The site: static files under a strict content security policy. */
    Web("web"),

    /** The storage of the sync API: sealed journals kept in one SQLite file. */
    Sync("sync"),
    ;

    companion object {
        /**
         * Reads a comma-separated list such as `web`. A blank or missing value switches nothing on; a name
         * that is not a module is an error, so that a typo cannot leave a module silently off.
         */
        fun parse(value: String?): Set<ServerModule> =
            value.orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.map { id ->
                entries.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown module: $id")
            }.toSet()
    }
}
