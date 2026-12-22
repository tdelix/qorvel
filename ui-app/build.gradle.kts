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

    sourceSets {
        commonMain.dependencies {
            api(project(":resources"))
            api(libs.compose.runtime)
            api(libs.compose.ui)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(compose.desktop.currentOs)
        }
        jvmTest { kotlin.srcDir(shareHardcodedTextCheck.map { it.destinationDir }) }
    }
}

tasks.withType<Test>().configureEach {
    val record = providers.gradleProperty("qorvel.recordReferences").isPresent
    systemProperty("qorvel.record", record)
    systemProperty("qorvel.references", layout.projectDirectory.dir("src/jvmTest/references").asFile.path)
}
