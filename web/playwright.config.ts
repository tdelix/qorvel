import { existsSync } from 'node:fs'
import { defineConfig, devices } from '@playwright/test'

const port = 4173
const address = `http://127.0.0.1:${port}`

// The Chromium of the system when there is one; otherwise the one `playwright install` downloads.
const chromium = process.env['CHROMIUM_PATH'] ?? ['/usr/bin/chromium'].find((path) => existsSync(path))

export default defineConfig({
  testDir: 'tests',
  forbidOnly: true,
  // One set of reference pictures, drawn by the Chromium of the machine that checks the site.
  snapshotPathTemplate: '{testDir}/__screenshots__/{arg}{ext}',
  use: {
    ...devices['Pixel 7'],
    baseURL: address,
    launchOptions: chromium ? { executablePath: chromium } : {},
  },
  webServer: {
    command: `vite preview --host 127.0.0.1 --port ${port} --strictPort`,
    url: address,
    // Another checkout may be serving its own site on this port.
    reuseExistingServer: false,
  },
})
