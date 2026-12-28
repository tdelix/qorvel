package io.github.zimbrel.qorvel.syncclient

/**
 * How long a request to a storage may take, its whole answer read: one that gives a byte now and then is never silent for the client. It has [least] milliseconds, and those that what is
 * sent or received takes over a line of [bytesPerSecond]: 50 MiB have 28 minutes.
 */
class AnswerTime(private val least: Long = 60_000, private val bytesPerSecond: Long = 32 * 1024) {
    fun millisFor(bytes: Long): Long = least + bytes * 1_000 / bytesPerSecond
}
