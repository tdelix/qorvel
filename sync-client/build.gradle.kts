// The client of the Docker storage: the SyncStore of spec/store over HTTP and server-sent events (Ktor client).
// A module of its own, not a package of :core: nothing in the TV app links it, and nothing starts it.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // The contract the client implements, and the errors it throws.
    api(project(":spec-store"))
    // What the engine of the app asks of a storage.
    api(project(":core"))
    api(libs.ktor.client.core)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(project(":server"))
    testImplementation(libs.logback.classic)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotlinx.coroutines.test)
}
