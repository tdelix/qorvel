// The client of the Docker storage: the SyncStore of spec/store over HTTP and server-sent events (Ktor client).
// A module of its own, not a package of :core: the TV app alone links it, and nothing here starts by itself.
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
    // A real engine, for the suite against a running container.
    testImplementation(libs.ktor.client.okhttp)
}

// It needs a running container: ContainerConformance.kt says how it is played.
tasks.test {
    filter { excludeTestsMatching("*.ContainerConformanceTest") }
}

// All that `java -cp 'sync-client/build/outputs/container-conformance/*'` needs to play the suite where the container runs.
val testJar = tasks.register<Jar>("testJar") {
    archiveClassifier.set("tests")
    from(sourceSets.test.get().output)
}
tasks.register<Sync>("containerConformance") {
    from(testJar, tasks.jar, configurations.testRuntimeClasspath)
    into(layout.buildDirectory.dir("outputs/container-conformance"))
    // Two jars of one name would leave one out: better no directory at all.
    duplicatesStrategy = DuplicatesStrategy.FAIL
}
