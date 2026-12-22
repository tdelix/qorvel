import { mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { gzipSync } from 'node:zlib'
import { build } from 'vite'
import { afterEach, beforeEach, expect, test } from 'vitest'
import { requireSharedModule } from './shared-module.ts'

let folder = ''
beforeEach(() => {
  folder = mkdtempSync(join(tmpdir(), 'site-'))
})
afterEach(() => rmSync(folder, { recursive: true, force: true }))

test('a site without the shared module says what to run', () => {
  expect(() => requireSharedModule(folder)).toThrow('./gradlew :shared:webModule')
  writeFileSync(join(folder, 'shared.mjs'), '')
  expect(() => requireSharedModule(folder)).toThrow('missing (shared.d.mts in')
  writeFileSync(join(folder, 'shared.d.mts'), '')
  expect(() => requireSharedModule(folder)).not.toThrow()
})

test('the shared module stays light for the browser', async () => {
  const built = await build({
    configFile: false,
    logLevel: 'silent',
    build: {
      write: false,
      target: ['chrome89', 'firefox89', 'safari15'],
      rolldownOptions: { input: join(import.meta.dirname, '../src/shared/shared.mjs'), preserveEntrySignatures: 'strict' },
    },
  })
  if (!('output' in built)) throw new Error('One build was asked for')
  const code = built.output.map((file) => (file.type === 'chunk' ? file.code : '')).join('')
  const kib = gzipSync(code, { level: 9 }).length / 1024
  console.info(`shared module: ${kib.toFixed(1)} KiB compressed, ${(code.length / 1024).toFixed(1)} KiB as is`)
  expect(kib).toBeLessThan(100)
})
