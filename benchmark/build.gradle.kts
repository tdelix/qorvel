// Measures the app as a viewer gets it, on the API 24 emulator: the R8-reduced build of app-tv (its benchmark build type,
// x86, debug key, never published), started and driven from this separate test APK by Macrobenchmark.
// Run on an emulator that is already up: .github/scripts/run-benchmark.sh, which also checks the budgets.
plugins {
    alias(libs.plugins.android.test)
}

android {
    namespace = "io.github.zimbrel.qorvel.benchmark"
    compileSdk = 37
    targetProjectPath = ":app-tv"
    // Runs in its own process, apart from the app it starts, kills and starts again.
    experimentalProperties["android.experimental.self-instrumenting"] = true

    defaultConfig {
        minSdk = 24
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The emulator is the bench, by choice: its figures are compared with each other, and to the budgets.
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
        // The JSON of the results, which the budgets are checked against: written by default only where Android 10's
        // additional test output exists.
        testInstrumentationRunnerArguments["androidx.benchmark.output.enable"] = "true"
        // The app's build the emulator measures (app-tv's benchmark build type exists for github alone).
        missingDimensionStrategy("distribution", "github")
    }

    buildTypes {
        // Matches app-tv's: the build measured.
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
        // Matches the build of app-tv the baseline profile is generated on (.github/scripts/run-profile.sh).
        create("nonMinifiedBenchmark") { initWith(getByName("benchmark")) }
    }
}

androidComponents {
    beforeVariants { it.enable = it.buildType == "benchmark" || it.buildType == "nonMinifiedBenchmark" }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.junit)
    // The list and its streams, served from this process: the app reaches them at 127.0.0.1, never a real source.
    implementation(project(":test-streams"))
}
