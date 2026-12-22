plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

// The app of the PC: a window over :ui-app, the database and the key in the user's data folder. Nothing is published from here.
kotlin {
    jvmToolchain(21)
}

// The date of the build, a floor for the clock guards of the user's changes, as BuildInfo is for the TV: SOURCE_DATE_EPOCH, else the
// last commit's date, read through providers so that the configuration cache tracks them.
val buildTime: Provider<String> = providers.environmentVariable("SOURCE_DATE_EPOCH").orElse(
    providers.exec { commandLine("git", "log", "-1", "--format=%ct") }.standardOutput.asText,
)

abstract class GenerateDesktopBuild : DefaultTask() {
    @get:Input
    abstract val buildTimeEpochSeconds: Property<String>

    @get:Input
    abstract val appVersion: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val seconds = buildTimeEpochSeconds.get().trim().toLongOrNull() ?: error("not a date: ${buildTimeEpochSeconds.get()}")
        outputDir.get().asFile.resolve("qorvel-desktop-build.properties")
            .writeText("buildTimeEpochSeconds=$seconds\nappVersion=${appVersion.get()}\n")
    }
}

val generateDesktopBuild = tasks.register<GenerateDesktopBuild>("generateDesktopBuild") {
    buildTimeEpochSeconds.set(buildTime)
    appVersion.set(providers.gradleProperty("qorvel.desktopVersion").orElse("0.0.15"))
    outputDir.set(layout.buildDirectory.dir("generated/desktopBuild"))
}

sourceSets.main { resources.srcDir(generateDesktopBuild.map { it.outputDir }) }

dependencies {
    implementation(project(":ui-app"))
    implementation(project(":core"))
    implementation(project(":resources"))
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.foundation)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

compose.desktop {
    application {
        mainClass = "io.github.zimbrel.qorvel.desktop.MainKt"
    }
}

tasks.test {
    useJUnitPlatform()
}
