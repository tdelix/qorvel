package io.github.zimbrel.qorvel.core.classify

import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.system.exitProcess

/**
 * Renews the copy of the iptv-org database the app carries, from the development machine only (`:core:updateChannelDatabase`):
 * the app and the ordinary build never download it.
 *
 * - `channels <commit> <directory>`: `data/channels.csv` at that commit, reduced, with its source;
 * - `list <file> <directory>`: the app's own list of channels, reduced to the columns it reads;
 * - `casing - <directory>`: the table of how the copy in place writes its words, made again without any network.
 *
 * The table of how the copy writes its words ([CasingTable]) is made with it, each time.
 */
fun main(args: Array<String>) {
    val (command, from, directory) = args.toList().takeIf { it.size == 3 } ?: usage()
    val target = File(directory).also { it.mkdirs() }
    when (command) {
        "channels" -> {
            require(COMMIT.matches(from)) { "a full commit of iptv-org/database is expected, not '$from'" }
            val address = "$REPOSITORY/raw/$from/data/channels.csv"
            val reduced = ChannelDatabaseReduction.reduce(download(address), ClassifyDictionaries.bundled.countries)
            target.resolve(ChannelDatabase.CHANNELS).writeText(reduced)
            target.resolve(CasingTable.FILE).writeText(CasingTable.of(reduced))
            target.resolve(ChannelDatabase.SOURCE).writeText(
                "$REPOSITORY data/channels.csv\ncommit $from\nread ${LocalDate.now(ZoneOffset.UTC)}\nlicense Unlicense\n",
            )
            println("${reduced.lines().size - 2} channels from $from")
        }
        "list" -> target.resolve(ChannelDatabase.LIST).writeText(QorvelChannelList.reduce(File(from).readText()))
        "casing" -> target.resolve(CasingTable.FILE).writeText(CasingTable.of(target.resolve(ChannelDatabase.CHANNELS).readText()))
        else -> usage()
    }
}

private fun download(address: String): String {
    val connection = URI(address).toURL().openConnection() as HttpURLConnection
    connection.connectTimeout = TIMEOUT_MS
    connection.readTimeout = TIMEOUT_MS
    try {
        check(connection.responseCode == HttpURLConnection.HTTP_OK) { "$address: HTTP ${connection.responseCode}" }
        return connection.inputStream.use { it.readBytes().decodeToString() }
    } finally {
        connection.disconnect()
    }
}

private fun usage(): Nothing {
    System.err.println("usage: channels <commit> <directory> | list <file> <directory> | casing - <directory>")
    exitProcess(2)
}

private const val REPOSITORY = "https://github.com/iptv-org/database"
private const val TIMEOUT_MS = 30_000
private val COMMIT = Regex("[0-9a-f]{40}")
