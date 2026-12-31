package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.spec.store.Capability
import io.github.zimbrel.qorvel.spec.store.StoreConformance
import io.github.zimbrel.qorvel.spec.store.Subject
import org.junit.Rule

/** The conformance suite, played through HTTP against the real server: the client is a storage like any other. */
class ClientConformanceTest : StoreConformance() {
    @get:Rule
    val testServer = TestServers()

    override fun subject(): Subject {
        val server = testServer()
        return Subject(server.store(), server.vault, server.first, Capability.entries.toSet(), server.clock::advance)
    }
}
