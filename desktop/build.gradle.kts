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

/**
 * The packages of the engine that Debian and Ubuntu carry, either of which will do, the one to install first. Nowhere else are they named: the
 * app that misses its engine, the .deb and the trial of the .deb are told of them.
 */
val enginePackages = listOf("libmpv2", "libmpv1")

abstract class GenerateDesktopBuild : DefaultTask() {
    @get:Input
    abstract val buildTimeEpochSeconds: Property<String>

    @get:Input
    abstract val appVersion: Property<String>

    @get:Input
    abstract val enginePackage: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val seconds = buildTimeEpochSeconds.get().trim().toLongOrNull() ?: error("not a date: ${buildTimeEpochSeconds.get()}")
        outputDir.get().asFile.resolve("qorvel-desktop-build.properties")
            .writeText("buildTimeEpochSeconds=$seconds\nappVersion=${appVersion.get()}\nenginePackage=${enginePackage.get()}\n")
    }
}

val generateDesktopBuild = tasks.register<GenerateDesktopBuild>("generateDesktopBuild") {
    buildTimeEpochSeconds.set(buildTime)
    // That of the TV and the phone, unless another one is asked for.
    appVersion.set(providers.gradleProperty("qorvel.desktopVersion").orElse(providers.gradleProperty("qorvel.versionNumber").map { "0.0.$it" }))
    enginePackage.set(enginePackages.first())
    outputDir.set(layout.buildDirectory.dir("generated/desktopBuild"))
}

sourceSets.main { resources.srcDir(generateDesktopBuild.map { it.outputDir }) }

// The icon of the packages is that of the window too.
tasks.processResources { from("packaging/qorvel.png") }

// The trial of the two engines a PC may play with, a program apart: it shares with the app what draws the pictures, and vlcj stays in it.
val trial: SourceSet = sourceSets.create("trial")

/** What the trial takes of the app: nothing that needs its other modules. */
val sharedWithTrial = listOf("io/github/zimbrel/qorvel/tv/player/Picture*", "io/github/zimbrel/qorvel/tv/player/EngineMissing*", "io/github/zimbrel/qorvel/tv/player/EngineLack*", "io/github/zimbrel/qorvel/tv/player/mpv/**", "io/github/zimbrel/qorvel/desktop/picture/**")

dependencies {
    implementation(project(":ui-app"))
    implementation(project(":player"))
    implementation(project(":core"))
    implementation(project(":resources"))
    implementation(libs.okhttp)
    implementation(libs.jna)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.foundation)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver3)
    testImplementation(project(":test-streams"))
    testImplementation(trial.output)
    "trialImplementation"(sourceSets.main.get().output)
    "trialImplementation"(compose.desktop.currentOs)
    "trialImplementation"(libs.compose.foundation)
    "trialImplementation"(libs.kotlinx.coroutines.core)
    "trialImplementation"(libs.kotlinx.coroutines.swing)
    "trialImplementation"(libs.jna)
    "trialImplementation"(libs.jna.platform)
    "trialImplementation"(libs.vlcj)
}

configurations.named("trialRuntimeClasspath") {
    // The same classes as JNA's own archives, of another version: vlcj asks for those made for modules.
    exclude(group = "net.java.dev.jna", module = "jna-jpms")
    exclude(group = "net.java.dev.jna", module = "jna-platform-jpms")
    // Neither its widgets nor its tools are used.
    exclude(group = "org.jetbrains.compose.material")
    exclude(group = "org.jetbrains.compose.ui", module = "ui-tooling-preview")
}

val trialJar = tasks.register<Jar>("trialJar") {
    archiveBaseName.set("essai-moteurs")
    from(trial.output)
    from(sourceSets.main.get().output.classesDirs) { include(sharedWithTrial) }
}

// What the user unpacks and runs, its streams apart: desktop/trial/package.sh makes them and the archive.
tasks.register<Sync>("trialProgram") {
    from("trial") { include("lancer.sh", "LISEZMOI.txt") }
    into("lib") {
        from(trialJar)
        from(configurations.named("trialRuntimeClasspath")) { include("*.jar") }
    }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("outputs/trial/qorvel-essai-moteurs"))
}

/**
 * What the app needs of Java beside what the plugin always keeps: java.base, java.desktop, java.logging and jdk.crypto.ec. The database is reached
 * through java.sql; without jdk.localedata, Java knows the names of the countries and how numbers are written in English alone.
 */
val javaModules = listOf("java.sql", "jdk.localedata")

compose.desktop {
    application {
        mainClass = "io.github.zimbrel.qorvel.desktop.MainKt"
        // No format is asked of the plugin: it cannot say what a .deb depends on, desktopDeb does.
        nativeDistributions {
            modules(*javaModules.toTypedArray())
            packageVersion = generateDesktopBuild.get().appVersion.get()
            description = "Watch the TV of your own sources"
            vendor = "QorveL"
            licenseFile.set(rootProject.file("LICENSE"))
            // Here and not under linux, which names the .deb of the plugin alone: the image would take the name of the module.
            packageName = "qorvel"
            linux {
                iconFile.set(layout.projectDirectory.file("packaging/qorvel.png"))
            }
        }
    }
}

// The texts that the licenses of what the packages hold ask to be given with it, and the table of its libraries.
val licenses = tasks.register<Sync>("licenses") {
    from("packaging/licenses")
    from(rootProject.file("LICENSE")) { rename { "qorvel.txt" } }
    from(rootProject.file("resources/src/commonMain/composeResources/files/archivo-ofl.txt"))
    into(layout.buildDirectory.dir("licenses"))
}

/** Tells the tests the libraries that the packages hold, each as group:name:version. */
abstract class PackagedLibraries : CommandLineArgumentProvider {
    @get:Input
    abstract val names: ListProperty<String>

    override fun asArguments() = listOf("-Dqorvel.libraries=${names.get().joinToString(",")}")
}

val packagedLibraries = objects.newInstance<PackagedLibraries>().apply {
    names.set(configurations.runtimeClasspath.flatMap { it.incoming.artifacts.resolvedArtifacts }.map { libraries ->
        libraries.mapNotNull { (it.id.componentIdentifier as? ModuleComponentIdentifier)?.displayName }.sorted()
    })
}

// The app with its own Java, where the builds leave what they give: what the packages are made from.
val desktopImage = tasks.register<Sync>("desktopImage") {
    dependsOn("createDistributable")
    from(layout.buildDirectory.dir("compose/binaries/main/app"))
    // Beside the archives: what jpackage takes of an image to make a package.
    from(licenses) { into("qorvel/lib/app/licenses") }
    // Some of the files of Java cannot be written (0444, to which 0200 is added): the next image could not take their place.
    eachFile {
        val given = permissions.toUnixNumeric()
        permissions { unix(given or 128) }
    }
    into(layout.buildDirectory.dir("outputs/package/image"))
}

/** All that the Java of the packages has. */
val packagedModules = javaModules + listOf("java.base", "java.desktop", "java.logging", "jdk.crypto.ec")

/** A Java of these modules, stripped of nothing. */
abstract class LinkedJava @Inject constructor(private val exec: ExecOperations, private val files: FileSystemOperations) : DefaultTask() {
    @get:Input
    abstract val jlink: Property<String>

    @get:Input
    abstract val modules: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun link() {
        // It wants to make the folder itself.
        files.delete { delete(outputDir) }
        exec.exec { commandLine(jlink.get(), "--add-modules", modules.get().joinToString(","), "--no-header-files", "--no-man-pages", "--output", outputDir.get().asFile.path) }
    }
}

// What the tests open windows with: the Java of a build may be one without any, though its modules have what opens them, as those of the packages do.
val windowJava = tasks.register<LinkedJava>("windowJava") {
    jlink.set(javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath.file("bin/jlink").asFile.path })
    modules.set(packagedModules)
    outputDir.set(layout.buildDirectory.dir("windowJava"))
}

tasks.test {
    // Without an image, the modules alone are tried, on the Java of the build.
    systemProperty("qorvel.modules", packagedModules.joinToString(","))
    inputs.files(windowJava).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("windowJava")
    systemProperty("qorvel.windowJava", layout.buildDirectory.dir("windowJava").get().asFile.path)
    inputs.files(licenses).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("licenses")
    systemProperty("qorvel.licenses", layout.buildDirectory.dir("licenses").get().asFile.path)
    jvmArgumentProviders.add(packagedLibraries)
}

tasks.register<Test>("packageTest") {
    description = "Runs the app of the image, with the only Java modules kept in it, and reads its licenses."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/DesktopPackageTest*", "**/DesktopLicensesTest*")
    inputs.files(desktopImage).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("image")
    systemProperty("qorvel.image", layout.buildDirectory.dir("outputs/package/image/qorvel").get().asFile.path)
    systemProperty("qorvel.licenses", layout.buildDirectory.dir("outputs/package/image/qorvel/lib/app/licenses").get().asFile.path)
    jvmArgumentProviders.add(packagedLibraries)
    systemProperty("qorvel.captures", layout.buildDirectory.dir("outputs/captures").get().asFile.path)
}

/** As a .deb says what it depends on. */
val enginePackage = enginePackages.joinToString(" | ")

/** A .deb of the image. The plugin makes one too, but has no word for what it depends on. */
abstract class DesktopDeb @Inject constructor(private val exec: ExecOperations, private val files: FileSystemOperations) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val image: DirectoryProperty

    /** What replaces the files that jpackage writes by itself. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val resources: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val license: RegularFileProperty

    @get:Input
    abstract val jpackage: Property<String>

    @get:Input
    abstract val packageVersion: Property<String>

    @get:Input
    abstract val engine: Property<String>

    /** The packages that jpackage finds on the machine of the build and that other systems name otherwise, with what to ask for instead. */
    @get:Input
    abstract val namedOtherwise: MapProperty<String, String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun make() {
        files.delete { delete(outputDir) }
        exec.exec {
            commandLine(
                jpackage.get(), "--type", "deb", "--app-image", image.get().asFile.path, "--dest", outputDir.get().asFile.path,
                "--name", "qorvel", "--linux-package-name", "qorvel", "--app-version", packageVersion.get(),
                "--description", "Watch the TV of your own sources", "--vendor", "QorveL", "--license-file", license.get().asFile.path,
                "--linux-app-category", "video", "--linux-package-deps", engine.get(), "--linux-shortcut", "--resource-dir", resources.get().asFile.path,
                // An address that is nobody's: a package asks for one.
                "--linux-deb-maintainer", "nobody@qorvel.invalid",
            )
        }
        askForEitherName(outputDir.get().asFile.listFiles().orEmpty().single())
    }

    /** jpackage lets packages be added to those it found, not changed. */
    private fun askForEitherName(deb: File) {
        val unpacked = temporaryDir.resolve("unpacked")
        files.delete { delete(unpacked) }
        exec.exec { commandLine("dpkg-deb", "-R", deb.path, unpacked.path) }
        val control = unpacked.resolve("DEBIAN/control")
        control.writeText(control.readLines().joinToString("\n", postfix = "\n") { line ->
            if (!line.startsWith("Depends: ")) line
            else "Depends: " + line.removePrefix("Depends: ").split(",").joinToString(", ") { it.trim().let { name -> namedOtherwise.get()[name] ?: name } }
        })
        exec.exec { commandLine("dpkg-deb", "--root-owner-group", "-b", unpacked.path, deb.path) }
        files.delete { delete(unpacked) }
    }
}

// Asks for dpkg-deb and fakeroot.
val desktopDeb = tasks.register<DesktopDeb>("desktopDeb") {
    image.set(layout.dir(desktopImage.map { it.destinationDir.resolve("qorvel") }))
    resources.set(layout.projectDirectory.dir("packaging/deb"))
    license.set(rootProject.layout.projectDirectory.file("LICENSE"))
    jpackage.set(javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath.file("bin/jpackage").asFile.path })
    packageVersion.set(generateDesktopBuild.flatMap { it.appVersion })
    engine.set(enginePackage)
    // Both have the libjpeg.so.62 that the Java of Debian reads JPEG pictures with; the libjpeg-turbo of Ubuntu is of another ABI.
    namedOtherwise.put("libjpeg62-turbo", "libjpeg62-turbo | libjpeg62")
    outputDir.set(layout.buildDirectory.dir("outputs/package/deb"))
}

/** Opens and closes what was packaged, on a screen that is not there: asks for xvfb and xdotool. */
fun tryPackage(name: String, packaged: Any, vararg arguments: String) = tasks.register<Exec>(name) {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    dependsOn(packaged)
    environment("ENGINE_PACKAGE", enginePackage)
    workingDir(layout.buildDirectory.dir("outputs/package"))
    commandLine("bash", rootProject.file(".github/scripts/try-desktop-package.sh").path, *arguments)
}

tryPackage("tryDesktopImage", desktopImage, "image/qorvel", "../../reports/desktop-package/image")
tryPackage("tryDesktopDeb", desktopDeb, "deb", "../../reports/desktop-package/deb")

// The contract every engine passes, as :player and :app-tv run it.
sourceSets.test { kotlin.srcDir(rootProject.file("player/src/playerContract/kotlin")) }

// The engine that records, as the tests of the player, of the TV and of :ui-app have it.
sourceSets.test { kotlin.srcDir(rootProject.file("player/src/playerDoubles/kotlin")) }

// Where the tests leave the pictures of the window, to be looked at.
tasks.test { systemProperty("qorvel.captures", layout.buildDirectory.dir("outputs/captures").get().asFile.path) }
