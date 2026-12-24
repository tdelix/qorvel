import java.security.MessageDigest

// The Docker server: a JVM application whose modules (sync, web) are switched on by QORVEL_MODULES.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.default.headers)
    implementation(libs.ktor.server.conditional.headers)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.sqldelight.runtime)
    implementation(libs.sqldelight.sqlite.driver)
    implementation(libs.sqlite.jdbc)
    runtimeOnly(libs.logback.classic)

    testImplementation(libs.junit)
    testImplementation(project(":spec-store"))
    testImplementation(libs.logback.classic)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotlinx.coroutines.test)
}

sqldelight {
    databases {
        create("ServerDatabase") {
            packageName.set("io.github.zimbrel.qorvel.server.db")
            // The server runs a recent SQLite of its own; the oldest dialect keeps the schema and the app's habits alike.
            dialect(libs.sqldelight.sqlite.dialect)
            schemaOutputDirectory.set(file("src/main/sqldelight/databases"))
            verifyMigrations.set(true)
        }
    }
}

// The site goes into the jar as `pnpm run build` left it in web/dist, and only if it is there: nothing here runs Node, and what does
// not need the site is built without it. `serverWithSite` is what refuses to go on without it.
val site = rootDir.resolve("web/dist")
tasks.processResources {
    from(site) { into("web") }
}

val requireSite = tasks.register("requireSite") {
    val index = site.resolve("index.html")
    doLast {
        if (!index.isFile) throw GradleException("The site is not built: no $index. Run `./gradlew :shared:webModule`, then `pnpm run build` in web/.")
    }
}
tasks.processResources { mustRunAfter(requireSite) }

// Asks the server of the jar for every file of the site. The jar comes before the page the other tests make do with.
val siteTest = tasks.register<Test>("siteTest") {
    dependsOn(requireSite)
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = files(tasks.jar) + sourceSets.test.get().runtimeClasspath
    filter { includeTestsMatching("*.SiteTest") }
    inputs.files(site).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("site")
    systemProperty("qorvel.site", site.path)
}

// What the image of the server is made of: the jars of `serverJars`, the site inside.
tasks.register("serverWithSite") {
    dependsOn(requireSite, siteTest, "serverJars")
}

// verifyMigrations only hooks into `check`; the local unit loop runs test.
tasks.named<Test>("test") {
    dependsOn("verifySqlDelightMigration")
    // For siteTest alone, which needs the built site.
    filter { excludeTestsMatching("*.SiteTest") }
}

// For a run outside Docker: ./gradlew :server:run (QORVEL_MODULES=web,sync QORVEL_DATA=/tmp/qorvel QORVEL_PORT=8080).
tasks.register<JavaExec>("run") {
    mainClass.set("io.github.zimbrel.qorvel.server.MainKt")
    classpath = sourceSets.main.get().runtimeClasspath
}

// The files that the jars are made from, each with its hash, as `sha256sum` writes them: jars of another revision are told by it before
// any test runs against them. `web/scripts/server-jars.ts` makes the same list of the files that are there. The site, which those tests do not use, is left out.
val listSources = tasks.register("listSources") {
    val root = rootDir
    val sources = files("build.gradle.kts", rootDir.resolve("gradle/libs.versions.toml"), fileTree("src/main"))
    val list = layout.buildDirectory.file("sources/sources.sha256")
    inputs.files(sources).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(list)
    doLast {
        val lines = sources.files.associateBy { it.relativeTo(root).invariantSeparatorsPath }.toSortedMap().map { (path, file) ->
            val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            "${hash.joinToString("") { "%02x".format(it) }}  $path\n"
        }
        list.get().asFile.writeText(lines.joinToString(""))
    }
}

// What `java -cp 'server/build/outputs/server/*'` needs, for the tests of the web client against the real server.
tasks.register<Sync>("serverJars") {
    from(tasks.jar, configurations.runtimeClasspath, listSources)
    into(layout.buildDirectory.dir("outputs/server"))
}
