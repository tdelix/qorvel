import { createHash } from 'node:crypto'
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join, relative } from 'node:path'

/** In a built site, beside its files and never served: what the site was built from. */
export const siteSourcesFile = 'sources.sha256'

const files = ['gradle/libs.versions.toml', 'shared/build.gradle.kts']
const webFiles = ['index.html', 'package.json', 'pnpm-lock.yaml', 'server-headers.ts', 'tsconfig.json', 'vite.config.ts']
const webFolders = ['public', 'scripts', 'src', 'texts']
const texts = 'resources/src/commonMain/composeResources'

/** Made by the build, and only there once it ran: what they are made from is in the list instead. */
const isMade = (path: string) => /^web\/src\/(shared|texts)\//.test(path)
const isTest = (path: string) => /\.test\.tsx?$/.test(path)

/**
 * A line for each file that the site is made from, below the root of the project, as `sha256sum` writes them. The task `requireSite` of the server makes the same
 * list to refuse a site of other sources (`siteSources` in server/build.gradle.kts): the two change together.
 */
export function siteSourcesOf(root: string): string[] {
  const below = (folder: string) =>
    existsSync(join(root, folder))
      ? readdirSync(join(root, folder), { recursive: true, withFileTypes: true })
          .filter((entry) => entry.isFile())
          .map((entry) => relative(root, join(entry.parentPath, entry.name)))
      : []
  const paths = [
    ...files,
    ...webFiles.map((name) => `web/${name}`),
    ...webFolders.flatMap((name) => below(`web/${name}`)).filter((path) => !isMade(path) && !isTest(path)),
    ...below(texts).filter((path) => path.startsWith(`${texts}/values`)),
    ...below('shared/src').filter((path) => /^shared\/src\/[^/]*Main\//.test(path)),
  ]
  return paths.sort().map((path) => `${createHash('sha256').update(readFileSync(join(root, path))).digest('hex')}  ${path}`)
}

/** Says in the built site `folder` what it was built from. */
export function signSite(folder: string, root: string): void {
  writeFileSync(join(folder, siteSourcesFile), `${siteSourcesOf(root).join('\n')}\n`)
}
