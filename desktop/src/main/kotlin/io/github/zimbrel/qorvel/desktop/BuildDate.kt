package io.github.zimbrel.qorvel.desktop

import java.util.Properties
import kotlin.time.Instant

/** The date and the version of the build, written into the app when it is built. */
class BuildDate(val time: Instant, val version: String) {
    companion object {
        private const val FILE = "/qorvel-desktop-build.properties"

        private val written: Properties by lazy {
            checkNotNull(BuildDate::class.java.getResourceAsStream(FILE)) { "the build date is missing" }.use { Properties().apply { load(it) } }
        }

        fun read(): BuildDate = parse(written)

        /** The package to install for the library of the engine: the first of those the packages of the app ask for. */
        val enginePackage: String get() = checkNotNull(written.getProperty("enginePackage")) { "the package of the engine is missing" }

        internal fun parse(properties: Properties): BuildDate {
            val seconds = checkNotNull(properties.getProperty("buildTimeEpochSeconds")?.toLongOrNull()) { "the build date is not a date" }
            return BuildDate(Instant.fromEpochSeconds(seconds), properties.getProperty("appVersion").orEmpty().ifEmpty { "0.0.0" })
        }
    }
}
