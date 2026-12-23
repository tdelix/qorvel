import { mkdtemp, rm } from 'node:fs/promises'
import type { RequestListener } from 'node:http'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { build } from 'vite'
import { SiteServer } from './site-server.ts'

/** Builds a page of tests and serves it under the policy of the server, for the time of `use`, `api` being the storage it asks. */
export async function withBuiltPage(root: string, use: (address: string) => Promise<void>, api?: RequestListener): Promise<void> {
  const folder = await mkdtemp(join(tmpdir(), 'qorvel-page-'))
  try {
    await build({ configFile: false, root, logLevel: 'error', build: { outDir: folder, emptyOutDir: true, target: 'chrome89' } })
    const server = new SiteServer(folder, api)
    await server.start()
    try {
      await use(server.address)
    } finally {
      await server.stop()
    }
  } finally {
    await rm(folder, { recursive: true })
  }
}
