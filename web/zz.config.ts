import { defineConfig } from '@playwright/test'
import site from './playwright.config.ts'
export default defineConfig({ use: site.use!, testDir: 'tests', snapshotPathTemplate: site.snapshotPathTemplate!, outputDir: '/var/tmp/q3-step/zz-results' })
