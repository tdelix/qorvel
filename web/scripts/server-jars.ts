import { createHash } from 'node:crypto'
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'

/** Below the root of the project, where `:server:serverJars` puts the server and the list of what it was made from. */
export const serverJars = 'server/build/outputs/server'
const how = 'Run `./gradlew :server:serverJars` at the root of the project.'

/** Stops with what to run unless the server built under `root` is made from the files that are there now: the tests would tell of another one. */
export function requireServerJars(root: string): void {
  const list = join(root, serverJars, 'sources.sha256')
  if (!existsSync(join(root, serverJars, 'server.jar'))) throw new Error(`The server is not built. ${how}`)
  if (!existsSync(list)) throw new Error(`Nothing says what the server that is built was made from. ${how}`)
  const [built, now] = [readFileSync(list, 'utf8').split('\n').filter(Boolean), sourcesOf(root)]
  const others = [...built.filter((line) => !now.includes(line)), ...now.filter((line) => !built.includes(line))]
  const changed = [...new Set(others.map((line) => line.replace(/^\S+ {2}/, '')))].sort()
  if (changed.length > 0) throw new Error(`The server that is built is not that of these sources: ${changed.join(', ')} changed since. ${how}`)
}

/** A line for each file that the server is made from, as the task `listSources` of the server writes it. */
export function sourcesOf(root: string): string[] {
  const main = readdirSync(join(root, 'server/src/main'), { recursive: true, withFileTypes: true })
    .filter((entry) => entry.isFile())
    .map((entry) => join(entry.parentPath, entry.name).slice(root.length + 1))
  return ['gradle/libs.versions.toml', 'server/build.gradle.kts', ...main].sort().map((path) => `${createHash('sha256').update(readFileSync(join(root, path))).digest('hex')}  ${path}`)
}
