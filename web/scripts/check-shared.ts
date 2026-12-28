// Says what to run when the module built from :shared is not there, before the type checker gives a page of errors.
import { join } from 'node:path'
import { requireSharedModule } from './shared-module.ts'

try {
  requireSharedModule(join(import.meta.dirname, '../src/shared'))
} catch (error) {
  console.error((error as Error).message)
  process.exitCode = 1
}
