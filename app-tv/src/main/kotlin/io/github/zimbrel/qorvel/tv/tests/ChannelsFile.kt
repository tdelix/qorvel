package io.github.zimbrel.qorvel.tv.tests

import java.io.File
import java.io.IOException

/** The channel list in a file of [folder], the one a computer sees of the app [appId]; null as long as its storage is not there. */
internal class ChannelsFile(appId: String, private val folder: () -> File?) {

    /** Where it is, as a computer shows it. */
    val shownPath: String = "Android/data/$appId/files/$NAME"

    /** What [fill] writes, in the place of the former file, which stays whole when this fails; returns what [fill] does. */
    @Throws(IOException::class)
    suspend fun write(fill: suspend (Appendable) -> Int): Int {
        val folder = folder() ?: throw IOException("no shared storage")
        val written = File(folder, "$NAME.new")
        try {
            val count = written.bufferedWriter().use { fill(it) }
            if (!written.renameTo(File(folder, NAME))) throw IOException("the file could not be put in its place")
            return count
        } finally {
            written.delete()
        }
    }

    companion object {
        const val NAME = "qorvel-channels.csv"
    }
}
