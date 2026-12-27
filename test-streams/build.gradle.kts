// Test streams generated in memory and served by MockWebServer: a plain JVM library so
// the app's Robolectric and instrumented tests, and later the benchmark module, share the same bytes.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(libs.mockwebserver3)
}

// For an app that runs outside the tests: ./gradlew :test-streams:serveStreams -Pport=8765
tasks.register<JavaExec>("serveStreams") {
    mainClass.set("io.github.zimbrel.qorvel.teststreams.ServeStreamsKt")
    classpath = sourceSets.main.get().runtimeClasspath
    args(providers.gradleProperty("port").getOrElse("8765"))
}
