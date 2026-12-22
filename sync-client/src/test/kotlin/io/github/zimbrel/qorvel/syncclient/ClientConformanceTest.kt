package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.spec.store.Capability
import io.github.zimbrel.qorvel.spec.store.StoreConformance
import io.github.zimbrel.qorvel.spec.store.Subject

/** The conformance suite, played through HTTP against the real server: the client is a storage like any other. */
class ClientConformanceTest : StoreConformance() {
    override fun subject(): Subject {
        val server = TestServer()
        return Subject(server.store(), server.vault, server.first, Capability.entries.toSet(), server.clock::advance)
    }
}
