package io.github.zimbrel.qorvel.migrationcheck

import app.cash.sqldelight.core.SqlDelightDatabaseProperties
import app.cash.sqldelight.gradle.DriverInitializer
import java.util.Properties

/**
 * SQLDelight calls it in the process it starts to check the migrations, before it reads any schema. SchemaCrawler, which reads them, sorts
 * the tables in one thread while another changes what they are sorted by: from 32 tables on, the check fails at times on "Comparison
 * method violates its general contract!". One thread is enough here. That process gets no JVM option of Gradle's.
 */
class SingleThreadedCheck : DriverInitializer {
    override fun execute(properties: SqlDelightDatabaseProperties, driverProperties: Properties) {
        System.setProperty("SC_SINGLE_THREADED", "true")
        println("PROOF single=" + System.getProperty("SC_SINGLE_THREADED") + " in " + ProcessHandle.current().info().commandLine().orElse("?").take(60) + " args " + java.lang.management.ManagementFactory.getRuntimeMXBean().inputArguments)
    }
}
