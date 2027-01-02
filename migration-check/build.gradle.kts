// Runs in the process that checks the migrations, and nowhere else.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // Already on the classpath of that process.
    compileOnly(libs.sqldelight.gradle.plugin)
}
