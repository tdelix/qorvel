plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    // Required by the Compose Multiplatform plugin, though the module holds no composable.
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

// Translated texts, the Archivo font and the sign and name of the apps drawn as vectors, and nothing else: no screen,
// no logic. `core` never depends on this module; app-tv does.
kotlin {
    jvmToolchain(21)

    android {
        namespace = "io.github.zimbrel.qorvel.resources"
        compileSdk = 37
        minSdk = 24
        // Without it the texts are not packed into the AAR's assets: MissingResourceException at run time.
        androidResources.enable = true
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.compose.components.resources)
            // The Compose compiler checks the runtime is on the classpath, even with no composable to compile.
            implementation(libs.compose.runtime)
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "io.github.zimbrel.qorvel.resources"
    generateResClass = always
}
