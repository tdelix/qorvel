import { defineConfig } from '@playwright/test'
import site from '../playwright.config.ts'

const { forbidOnly, use } = site

// The tests that need the storage server and a Kotlin device: Gradle starts both (`:core:syncRig`), on free local ports, and prints them.
// Playwright keeps them for the run and hands the ports to the tests as RIG_SERVER_PORT and RIG_CONTROL_PORT (see rig.ts). GRADLE says what runs
// Gradle (default: the wrapper of the repository, which needs Java 21 here); RIG_JARS=1 runs what `:core:syncRigJars` left in core/build, wherever that was done.
const rig = 'core/build/outputs/syncRig'
const command = process.env['RIG_JARS']
  ? `exec java -cp '${rig}/classes:${rig}/*' io.github.zimbrel.qorvel.core.sync.rig.SyncRigKt`
  : `${process.env['GRADLE'] ?? './gradlew'} --console=plain --quiet :core:syncRig`

export default defineConfig({
  forbidOnly: forbidOnly!,
  use: use!,
  testDir: '.',
  testMatch: '*.rig.ts',
  // They drive the same device: one makes its vault while the other still needs its own.
  workers: 1,
  outputDir: '../test-results/rig',
  webServer: {
    command,
    cwd: '../..',
    wait: { stdout: /rig ready server=(?<rig_server_port>\d+) control=(?<rig_control_port>\d+)/ },
    timeout: 300_000,
    reuseExistingServer: false,
  },
})
