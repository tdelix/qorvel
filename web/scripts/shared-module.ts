import { existsSync } from 'node:fs'
import { join } from 'node:path'

const files = ['shared.mjs', 'shared.d.mts']

/** Stops with what to run when [folder] does not hold the module the app shares with the site: nothing here can build it. */
export function requireSharedModule(folder: string): void {
  const missing = files.filter((name) => !existsSync(join(folder, name)))
  if (missing.length === 0) return
  throw new Error(
    `The module shared with the app is missing (${missing.join(', ')} in ${folder}). ` +
      'Run `./gradlew :shared:webModule` at the root of the project; the site is then built without Gradle.',
  )
}
