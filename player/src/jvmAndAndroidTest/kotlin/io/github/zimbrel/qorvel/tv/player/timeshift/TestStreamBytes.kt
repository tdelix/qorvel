package io.github.zimbrel.qorvel.tv.player.timeshift

import io.github.zimbrel.qorvel.teststreams.TestStreams
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request

/** The bytes of the generated test streams, read once through a local server, as a recorder would read them. */
internal object TestStreamBytes {
    private val cache = mutableMapOf<String, ByteArray>()

    @Synchronized
    fun get(path: String): ByteArray = cache.getOrPut(path) {
        val http = OkHttpClient()
        MockWebServer().use { server ->
            server.dispatcher = TestStreams.dispatcher()
            server.start()
            try {
                http.newCall(Request.Builder().url(server.url(path)).build()).execute().use { response ->
                    check(response.isSuccessful) { "${response.code} for $path" }
                    response.body.bytes()
                }
            } finally {
                http.dispatcher.executorService.shutdown()
                http.connectionPool.evictAll()
            }
        }
    }

    /** One TS packet of [pid] carrying a PCR of [base] ticks at 90 kHz and [extension] ticks at 27 MHz. */
    fun pcrPacket(pid: Int, base: Long, extension: Int = 0, discontinuity: Boolean = false): ByteArray {
        val packet = ByteArray(PACKET_SIZE) { 0xFF.toByte() }
        packet[0] = 0x47
        packet[1] = (pid shr 8).toByte()
        packet[2] = pid.toByte()
        packet[3] = 0x20 // adaptation field only
        packet[4] = (PACKET_SIZE - 5).toByte()
        packet[5] = ((if (discontinuity) 0x80 else 0) or 0x10).toByte()
        packet[6] = (base shr 25).toByte()
        packet[7] = (base shr 17).toByte()
        packet[8] = (base shr 9).toByte()
        packet[9] = (base shr 1).toByte()
        packet[10] = (((base and 1).toInt() shl 7) or 0x7E or (extension shr 8)).toByte()
        packet[11] = extension.toByte()
        return packet
    }

    /** One TS packet of [pid] with no adaptation field. */
    fun plainPacket(pid: Int): ByteArray = ByteArray(PACKET_SIZE).also {
        it[0] = 0x47
        it[1] = (pid shr 8).toByte()
        it[2] = pid.toByte()
        it[3] = 0x10
    }

    const val PACKET_SIZE = 188
}
