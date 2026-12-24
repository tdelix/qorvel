import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { afterEach, beforeEach, expect, test } from 'vitest'
import { requireServerJars, serverJars, sourcesOf } from './server-jars.ts'

let root = ''
const put = (path: string, text = path) => {
  mkdirSync(dirname(join(root, path)), { recursive: true })
  writeFileSync(join(root, path), text)
}
const build = () => {
  put(`${serverJars}/server.jar`)
  put(`${serverJars}/sources.sha256`, sourcesOf(root).map((line) => `${line}\n`).join(''))
}
beforeEach(() => {
  root = mkdtempSync(join(tmpdir(), 'server-'))
  for (const path of ['gradle/libs.versions.toml', 'server/build.gradle.kts', 'server/src/main/kotlin/Main.kt', 'server/src/main/sqldelight/1.sqm']) put(path)
})
afterEach(() => rmSync(root, { recursive: true, force: true }))

test('a server that is not built, or that says nothing of what it is made from, is refused', () => {
  expect(() => requireServerJars(root)).toThrow('The server is not built. Run `./gradlew :server:serverJars`')
  put(`${serverJars}/server.jar`)
  expect(() => requireServerJars(root)).toThrow('Nothing says what')
  build()
  expect(() => requireServerJars(root)).not.toThrow()
})

test('a server of other sources is refused, by the names of what changed, until it is built again', () => {
  const changes = {
    'server/src/main/kotlin/Main.kt': () => put('server/src/main/kotlin/Main.kt', 'changed'),
    'server/src/main/kotlin/New.kt': () => put('server/src/main/kotlin/New.kt'),
    'server/src/main/sqldelight/1.sqm': () => rmSync(join(root, 'server/src/main/sqldelight/1.sqm')),
    'gradle/libs.versions.toml': () => put('gradle/libs.versions.toml', 'changed'),
  }
  for (const [path, change] of Object.entries(changes)) {
    build()
    change()
    expect(() => requireServerJars(root), path).toThrow(`not that of these sources: ${path} changed since. Run`)
    build()
    expect(() => requireServerJars(root), path).not.toThrow()
  }
})

test('what the server is not made from leaves it as it is', () => {
  build()
  for (const path of ['server/src/test/kotlin/MainTest.kt', 'server/Dockerfile', 'web/src/main.tsx']) put(path)
  expect(() => requireServerJars(root)).not.toThrow()
})
