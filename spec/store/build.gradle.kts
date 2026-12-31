// The conformance suite of the vault storages (docs/plan-j2.md, "SyncStore"): one contract, written on the interface, that the
// Docker server, the Cloudflare Worker, WebDAV and the synchronised folder each run through a subject of their own.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // The suites are abstract JUnit classes that other modules extend in their tests, where they have JUnit: the apps, which link the contract, must not.
    compileOnly(libs.junit)
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
}

// The classes named Faulty* run a suite against a storage with one fault and are meant to fail: only FaultsAreDetectedTest runs them.
tasks.named<Test>("test") {
    exclude("**/Faulty*")
}
