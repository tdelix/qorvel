// The Docker server: a JVM application whose modules (sync, web) are switched on by QORVEL_MODULES.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.call.logging)
    runtimeOnly(libs.logback.classic)

    testImplementation(libs.junit)
    testImplementation(libs.logback.classic)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotlinx.coroutines.test)
}

// For a run outside Docker: ./gradlew :server:run (QORVEL_MODULES=web QORVEL_PORT=8080).
tasks.register<JavaExec>("run") {
    mainClass.set("io.github.zimbrel.qorvel.server.MainKt")
    classpath = sourceSets.main.get().runtimeClasspath
}
