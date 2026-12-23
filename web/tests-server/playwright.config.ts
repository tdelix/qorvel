import { defineConfig } from '@playwright/test'
import site from '../playwright.config.ts'

const { forbidOnly, use } = site

// Apart from the other tests: these need Java 21 and the server, built by `./gradlew :server:serverJars`.
export default defineConfig({ forbidOnly: forbidOnly!, use: use!, testDir: '.', outputDir: '../test-results/server' })
