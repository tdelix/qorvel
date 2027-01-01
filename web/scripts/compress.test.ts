import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { brotliDecompressSync, gunzipSync } from 'node:zlib'
import { afterEach, beforeEach, expect, test } from 'vitest'
import { compressSite } from './compress.ts'

let site = ''
const long = 'const words = "the same again and again"\n'.repeat(50)
beforeEach(() => {
  site = mkdtempSync(join(tmpdir(), 'site-'))
  mkdirSync(join(site, 'assets'))
})
afterEach(() => rmSync(site, { recursive: true, force: true }))

test('each file has beside it two smaller copies that hold the same', () => {
  writeFileSync(join(site, 'assets/app.js'), long)
  compressSite(site)
  const br = readFileSync(join(site, 'assets/app.js.br'))
  const gz = readFileSync(join(site, 'assets/app.js.gz'))
  expect(brotliDecompressSync(br).toString()).toBe(long)
  expect(gunzipSync(gz).toString()).toBe(long)
  expect(br.length).toBeLessThan(long.length)
  expect(gz.length).toBeLessThan(long.length)
  expect(readFileSync(join(site, 'assets/app.js'), 'utf8')).toBe(long)
})

test('a picture, a font and a file too short to gain anything have none', () => {
  for (const name of ['icon.png', 'archivo.woff2']) writeFileSync(join(site, name), long)
  writeFileSync(join(site, 'short.js'), 'x')
  compressSite(site)
  expect(readdirSync(site).sort()).toEqual(['archivo.woff2', 'assets', 'icon.png', 'short.js'])
})
