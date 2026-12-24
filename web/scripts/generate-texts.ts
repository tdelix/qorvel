// Writes src/texts from the app's own texts (those named in texts/shared.json) and the site's (texts/values*).
// Node alone runs it: no Gradle, no package.
import { mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { collect, modules, readFolder } from './texts.ts'

const web = join(import.meta.dirname, '..')
const app = readFolder(join(web, '../resources/src/commonMain/composeResources'))
const site = readFolder(join(web, 'texts'))
const shared = JSON.parse(readFileSync(join(web, 'texts/shared.json'), 'utf8')) as string[]
const files = modules(collect({ app, site, shared }))

const folder = join(web, 'src/texts')
rmSync(folder, { recursive: true, force: true })
mkdirSync(folder, { recursive: true })
for (const [name, content] of Object.entries(files)) writeFileSync(join(folder, name), content)
