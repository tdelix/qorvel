package io.github.zimbrel.qorvel.tv.player.libvlc

import io.github.zimbrel.qorvel.tv.player.relay.StreamRelay

/**
 * Whether the device has a proxy for its network, as libVLC reads it. It would ask that proxy for the local addresses of [StreamRelay] too:
 * it looks at no exception, and has no option against it.
 */
fun isBehindProxy(): Boolean = !System.getProperty("http.proxyHost").isNullOrEmpty()
