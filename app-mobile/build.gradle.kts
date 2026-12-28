plugins {
    // The Android plugin the root build already has on its classpath, at the version of the catalogue.
    id("com.android.library")
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.zimbrel.qorvel.mobile"
    compileSdk = 37

    defaultConfig {
        minSdk = 24
    }

    buildFeatures {
        compose = true
    }

    // The screens are tested as the app that has them runs.
    testOptions.targetSdk = 37
    testOptions.unitTests.isIncludeAndroidResources = true
    testOptions.unitTests.all { it.maxHeapSize = "1g" }
    sourceSets {
        getByName("test") {
            // The doubles of :player the tests of the screens play with.
            kotlin.directories += rootProject.file("player/src/playerDoubles/kotlin").path
            kotlin.directories += rootProject.file("player/src/playerAndroidDoubles/kotlin").path
            // Those of the in-app update.
            kotlin.directories += rootProject.file("ui-app/src/updateDoubles/kotlin").path
            // The one shared check of hard-coded texts, as ui-app has it.
            kotlin.directories += "build/generated/hardcodedTextCheck/test/kotlin"
        }
    }
}

kotlin {
    jvmToolchain(21)
}

val shareHardcodedTextCheck = tasks.register<Sync>("shareHardcodedTextCheck") {
    from(rootDir.resolve("app-tv/src/test/kotlin/io/github/zimbrel/qorvel/tv/ui/text")) { include("HardcodedText.kt", "KotlinLexer.kt") }
    into(layout.buildDirectory.dir("generated/hardcodedTextCheck/test/kotlin"))
}
tasks.matching { it.name.startsWith("compile") && it.name.contains("UnitTestKotlin") }.configureEach { dependsOn(shareHardcodedTextCheck) }

tasks.withType<Test>().configureEach {
    val composeResources = rootProject.layout.projectDirectory.dir("resources/src/commonMain/composeResources")
    inputs.dir(composeResources).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("composeResources")
    systemProperty("qorvel.composeResources", composeResources.asFile.absolutePath)
    val shipped = fileTree("src") { include("**/*.kt"); exclude("test*/**") }
    inputs.files(shipped).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("shippedSources")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":player"))
    implementation(project(":resources"))
    implementation(project(":ui-app"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.conscrypt.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.espresso.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver3)
    testImplementation(project(":test-streams"))
    testImplementation(libs.media3.test.utils)
}
