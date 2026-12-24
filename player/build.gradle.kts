import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

// What plays a stream, for every app: the engine's interface, the pause buffer, and on Android the two engines, Media3 and
// libVLC. The gate that lets one stream open at a time is in :core, where the refreshes ask it too. No screen, no theme, nothing of an app. The JVM target has no engine yet.
kotlin {
    jvmToolchain(21)

    android {
        namespace = "io.github.zimbrel.qorvel.player"
        compileSdk = 37
        minSdk = 24
        withHostTest {
            // Robolectric reads the merged manifest and resources, at the target of the app.
            isIncludeAndroidResources = true
            targetSdk { version = release(37) }
        }
    }
    jvm()

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmAndAndroid") {
                withJvm()
                withCompilations { it.platformType == KotlinPlatformType.androidJvm }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
            api(libs.media3.exoplayer)
            implementation(libs.media3.exoplayer.hls)
            implementation(libs.media3.datasource.okhttp)
            implementation(libs.media3.ui.get().toString()) {
                // For the controls of its player alone: only its subtitles are used.
                exclude(group = "androidx.recyclerview")
            }
            implementation(libs.libvlc.get().toString()) {
                // For the views and the media browser it comes with: neither is used.
                exclude(group = "androidx.legacy")
            }
        }
        getByName("jvmAndAndroidTest") {
            // The contract of an engine and the fake one, shared with the tests of :app-tv.
            kotlin.srcDir("src/playerContract/kotlin")
            kotlin.srcDir("src/playerDoubles/kotlin")
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.junit)
                implementation(libs.okhttp.tls)
                implementation(libs.kotlinx.coroutines.test)
                implementation(project(":test-streams"))
            }
        }
        getByName("androidHostTest") {
            // The doubles of the two engines, shared with the tests of :app-tv too.
            kotlin.srcDir("src/playerAndroidDoubles/kotlin")
            dependencies {
                implementation(libs.robolectric)
                implementation(libs.androidx.test.core)
                implementation(libs.media3.test.utils)
                implementation(libs.media3.test.utils.robolectric)
            }
        }
    }
}

// One JVM runs every class, and Robolectric keeps the resources of each: the 512 MB Gradle gives run out.
tasks.withType<Test>().configureEach { maxHeapSize = "1g" }
