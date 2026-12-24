import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { afterEach, beforeEach, expect, test } from 'vitest'
import { signSite, siteSourcesFile, siteSourcesOf } from './site-sources.ts'

let root = ''
function write(path: string, content = path) {
  mkdirSync(dirname(join(root, path)), { recursive: true })
  writeFileSync(join(root, path), content)
}
const paths = () => siteSourcesOf(root).map((line) => line.slice(66))
const always = ['gradle/libs.versions.toml', 'shared/build.gradle.kts', ...['index.html', 'package.json', 'pnpm-lock.yaml', 'server-headers.ts', 'tsconfig.json', 'vite.config.ts'].map((name) => `web/${name}`)]

beforeEach(() => {
  root = mkdtempSync(join(tmpdir(), 'project-'))
  always.forEach((path) => write(path))
})
afterEach(() => rmSync(root, { recursive: true, force: true }))

test('what the site is made from is listed, and neither its tests nor what its build makes', () => {
  const counted = ['web/src/pair/code.ts', 'web/public/icons/a.png', 'web/texts/values-fr/strings.xml', 'shared/src/jsMain/a.kt', 'resources/src/commonMain/composeResources/values/strings.xml']
  const others = ['web/src/shared/shared.mjs', 'web/src/texts/fr.ts', 'web/src/pair/code.test.ts', 'web/src/app.test.tsx', 'web/tests/a.spec.ts', 'shared/src/jvmTest/a.kt', 'resources/src/commonMain/composeResources/font/a.ttf']
  ;[...counted, ...others].forEach((path) => write(path))
  expect(paths()).toEqual([...always, ...counted].sort())
})

test('a site says what it was built from, and a source that changed changes its line alone', () => {
  write('web/src/main.tsx', 'a')
  mkdirSync(join(root, 'web/dist'))
  signSite(join(root, 'web/dist'), root)
  const written = readFileSync(join(root, 'web/dist', siteSourcesFile), 'utf8')
  expect(written).toBe(`${siteSourcesOf(root).join('\n')}\n`)
  expect(written).toContain('ca978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb  web/src/main.tsx\n')
  write('web/src/main.tsx', 'b')
  expect(siteSourcesOf(root).filter((line) => !written.includes(line)).map((line) => line.slice(66))).toEqual(['web/src/main.tsx'])
})
