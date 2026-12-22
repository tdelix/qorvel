// The conformance suite of the vault storages (docs/plan-j2.md, "SyncStore"): one contract, written on the interface, that the
// Docker server, the Cloudflare Worker, WebDAV and the synchronised folder each run through a subject of their own.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // The suites are abstract JUnit classes that other modules extend in their tests.
    api(libs.junit)
    api(libs.kotlinx.coroutines.core)
}

// The classes named Faulty* run a suite against a storage with one fault and are meant to fail: only FaultsAreDetectedTest runs them.
tasks.named<Test>("test") {
    exclude("**/Faulty*")
}
