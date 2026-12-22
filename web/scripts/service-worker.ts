import { createHash } from 'node:crypto'
import { readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join, relative } from 'node:path'

/**
 * What a visit needs. The icons of the installed app and the licences are left to the server, and so is the QR code
 * reader: it is heavy, and there is no pairing without the network anyway.
 */
const isKept = (path: string) => ['/index.html', '/favicon.svg', '/manifest.json'].includes(path) || (path.startsWith('/assets/') && !path.startsWith('/assets/zxing'))

/** Tells the service worker of a built site which files to keep, under a version drawn from their contents. */
export function stampServiceWorker(folder: string): void {
  const files = readdirSync(folder, { recursive: true, withFileTypes: true })
    .filter((entry) => entry.isFile())
    .map((entry) => `/${relative(folder, join(entry.parentPath, entry.name))}`)
    .filter(isKept)
    .sort()
  const hash = createHash('sha256')
  for (const path of files) hash.update(path).update('\0').update(readFileSync(join(folder, path))).update('\0')
  const site = { version: hash.digest('hex').slice(0, 16), files: files.map((path) => (path === '/index.html' ? '/' : path)) }

  const worker = join(folder, 'sw.js')
  const code = readFileSync(worker, 'utf8').replace(/^self\.site=.*\n/, '')
  writeFileSync(worker, `self.site=${JSON.stringify(site)};\n${code}`)
}
