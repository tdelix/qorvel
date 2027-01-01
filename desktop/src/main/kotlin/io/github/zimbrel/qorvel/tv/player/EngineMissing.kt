package io.github.zimbrel.qorvel.tv.player

/**
 * Carried by the exceptions of an engine this computer cannot run: something to tell the user, who may do something of it, rather than a
 * failure of a stream.
 */
interface EngineMissing {
    val lack: EngineLack
}

/** What keeps an engine from being had: its library is not there, is older than what is called of it, or is there and does not start. */
enum class EngineLack { ABSENT, TOO_OLD, UNUSABLE }
