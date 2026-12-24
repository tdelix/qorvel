import { join } from 'node:path'
import preact from '@preact/preset-vite'
import type { Plugin } from 'vite'
import { defineConfig } from 'vitest/config'
import { compressSite } from './scripts/compress.ts'
import { stampServiceWorker } from './scripts/service-worker.ts'
import { signSite } from './scripts/site-sources.ts'
import { serverHeaders } from './server-headers.ts'

const finishedSite: Plugin = {
  name: 'qorvel-finished-site',
  apply: 'build',
  writeBundle: {
    order: 'post',
    handler: ({ dir }) => {
      if (!dir) return
      stampServiceWorker(dir)
      compressSite(dir)
      signSite(dir, join(import.meta.dirname, '..'))
    },
  },
}

export default defineConfig({
  // Nothing here comes from React: an import of it is a mistake, not something to redirect.
  plugins: [preact({ reactAliasesEnabled: false }), finishedSite],
  build: {
    // Older than what the site needs: a browser must be able to read the page that turns it away.
    target: ['chrome89', 'firefox89', 'safari15'],
    // The policy refuses fonts given as data: URLs, so every asset stays a file.
    assetsInlineLimit: 0,
    rolldownOptions: {
      input: { index: 'index.html', sw: 'src/service-worker.ts' },
      output: {
        // The address of the service worker never changes, and its place gives it the whole site.
        entryFileNames: (chunk) => (chunk.name === 'sw' ? 'sw.js' : 'assets/[name]-[hash].js'),
      },
    },
  },
  preview: {
    headers: serverHeaders,
  },
  test: {
    include: ['{src,scripts}/**/*.test.{ts,tsx}'],
  },
})
