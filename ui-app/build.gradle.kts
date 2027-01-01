import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

// The theme and the screens shared by the phone, the tablet and the desktop app. The texts and the font come from :resources;
// `core` never depends on this module, app-tv takes its theme tokens from it.
// The check of hard-coded texts is app-tv's: its two files are compiled here too, from where they are.
val shareHardcodedTextCheck = tasks.register<Sync>("shareHardcodedTextCheck") {
    from(rootDir.resolve("app-tv/src/test/kotlin/io/github/zimbrel/qorvel/tv/ui/text")) { include("HardcodedText.kt", "KotlinLexer.kt") }
    into(layout.buildDirectory.dir("generated/hardcodedTextCheck/jvmTest/kotlin"))
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "io.github.zimbrel.qorvel.ui"
        compileSdk = 37
        minSdk = 24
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
            api(project(":resources"))
            api(project(":core"))
            api(project(":player"))
            implementation(libs.kotlinx.coroutines.core)
            api(libs.compose.runtime)
            api(libs.compose.ui)
            implementation(libs.compose.foundation)
        }
        named("jvmAndAndroidMain") {
            dependencies {
                // The logos, read by the TV, the phone and the PC.
                implementation(libs.coil.core)
                // The client of the storage of a vault, over the OkHttp that core brings already.
                implementation(project(":sync-client"))
                implementation(libs.ktor.client.okhttp)
                // The QR code that the site reads to join a vault, shown by the TV, the phone and the PC.
                implementation(libs.zxing.core)
            }
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.mockwebserver3)
            // The real storage of a vault, in the tests alone.
            implementation(project(":server"))
            implementation(libs.compose.navigation.event)
            implementation(compose.desktop.currentOs)
        }
        // The engine that records, as the tests of the player and of the TV have it.
        jvmTest { kotlin.srcDir(rootProject.file("player/src/playerDoubles/kotlin")) }
        // The devices of a vault that is not there, as the tests of the TV have them.
        jvmTest { kotlin.srcDir("src/vaultDoubles/kotlin") }
        jvmTest { kotlin.srcDir(shareHardcodedTextCheck.map { it.destinationDir }) }
    }
}

tasks.withType<Test>().configureEach {
    val record = providers.gradleProperty("qorvel.recordReferences").isPresent
    systemProperty("qorvel.record", record)
    systemProperty("qorvel.references", layout.projectDirectory.dir("src/jvmTest/references").asFile.path)
}
