import { mkdtemp, rm } from 'node:fs/promises'
import type { RequestListener } from 'node:http'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import type { Page } from '@playwright/test'
import { build } from 'vite'
import { SiteServer } from './site-server.ts'

/**
 * Builds a page of tests and serves it to `page` under the policy of the server, for the time of `use`, which may take the server away. `api` is the storage it asks.
 * The page is left before the server stops: it asks for a font only once a text in it is drawn, which may be after all that a test waits for.
 */
export async function withBuiltPage(page: Page, root: string, use: (address: string, server: SiteServer) => Promise<void>, api?: RequestListener): Promise<void> {
  const folder = await mkdtemp(join(tmpdir(), 'qorvel-page-'))
  try {
    await build({ configFile: false, root, logLevel: 'error', build: { outDir: folder, emptyOutDir: true, target: 'chrome89' } })
    const server = new SiteServer(folder, api)
    await server.start()
    try {
      await use(server.address, server)
      if (!page.isClosed()) await page.goto('about:blank')
    } finally {
      await server.stop()
    }
  } finally {
    await rm(folder, { recursive: true })
  }
}
