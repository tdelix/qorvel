package io.github.zimbrel.qorvel.ui.vault

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Emits each time that this computer has other addresses than the last ones it was seen with, be it between two collections: the laptop that is taken elsewhere, the cable in the place of the
 * Wi-Fi. The very first ones are no change, nor is a network that is lost then found again. Nothing of Java tells it: it is looked at [every] so often, while this is collected alone.
 */
fun networkChanges(every: Duration = 30.seconds, addresses: () -> Set<String> = ::addressesHere): Flow<Unit> {
    val last = AtomicReference<Set<String>?>()
    return flow {
        while (true) {
            // The system may refuse it now and then: it is as when there is none.
            val now = runCatching(addresses).getOrDefault(emptySet())
            if (now.isNotEmpty()) {
                val former = last.getAndSet(now)
                if (former != null && former != now) emit(Unit)
            }
            delay(every)
        }
    }.flowOn(Dispatchers.IO)
}

/** Those of IPv4: the others change by themselves on the same network. */
private fun addressesHere(): Set<String> = NetworkInterface.getNetworkInterfaces().asSequence()
    .filter { it.isUp && !it.isLoopback }
    .flatMap { it.inetAddresses.asSequence() }
    .filterIsInstance<Inet4Address>().filterNot { it.isLinkLocalAddress }
    .mapNotNullTo(sortedSetOf()) { it.hostAddress }
