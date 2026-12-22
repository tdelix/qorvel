plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

// What the web merges with the same code as the apps: the clock values, the sets and the positions of the overlay. Pure rules,
// without any dependency: no database, no network, no coroutine, so that the script the web downloads stays small.
kotlin {
    jvmToolchain(21)

    android {
        namespace = "io.github.zimbrel.qorvel.shared"
        compileSdk = 37
        minSdk = 24
    }
    jvm()
    // Compiled without Node. Its test tasks (jsTest, allTests, check) want to download one, from a repository the settings refuse.
    js {
        nodejs()
    }

    sourceSets {
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
