package io.github.zimbrel.qorvel.core.sources.stalker

/**
 * Typed failures of a Stalker portal. Messages are fixed: the portal's answers echo the MAC address,
 * the serial number and the token, so none of their text is quoted and no cause is chained.
 */
sealed class StalkerException(message: String) : Exception(message) {

    /** The portal gave no token, or refused a fresh one again. */
    class AuthRefused : StalkerException("portal refused the device")

    /** The answer is not the JSON the portal API describes. */
    class InvalidResponse : StalkerException("invalid answer from the portal")

    /** The channel list runs past [StalkerReader.MAX_PAGES] pages: a portal ignoring `p` would never end. */
    class TooManyPages : StalkerException("channel list exceeds the page limit")
}
