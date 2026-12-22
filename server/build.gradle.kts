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

// verifyMigrations only hooks into `check`; the local unit loop runs test.
tasks.named<Test>("test") {
    dependsOn("verifySqlDelightMigration")
}

// For a run outside Docker: ./gradlew :server:run (QORVEL_MODULES=web,sync QORVEL_DATA=/tmp/qorvel QORVEL_PORT=8080).
tasks.register<JavaExec>("run") {
    mainClass.set("io.github.zimbrel.qorvel.server.MainKt")
    classpath = sourceSets.main.get().runtimeClasspath
}

// What `java -cp 'server/build/outputs/server/*'` needs, for the tests of the web client against the real server.
tasks.register<Sync>("serverJars") {
    from(tasks.jar, configurations.runtimeClasspath)
    into(layout.buildDirectory.dir("outputs/server"))
}
