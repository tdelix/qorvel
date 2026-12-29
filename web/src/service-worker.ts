// Keeps the files of the site, and only those, so that it opens without the network. Nothing else goes through here:
// what the vault receives is neither kept nor even seen.
export {} // A module of its own for the type checker: its `self` is not the one of a page.

declare const self: ServiceWorkerGlobalScope & {
  /** Written at the head of this file once the site is built: what to keep, and a name that changes with it. */
  site: { version: string; files: string[] }
}

const prefix = 'qorvel-site-'
const name = prefix + self.site.version

self.addEventListener('install', (event) => {
  // Past the browser's own cache, which may still hold files of the version before.
  const files = self.site.files.map((path) => new Request(path, { cache: 'reload' }))
  event.waitUntil(caches.open(name).then((cache) => cache.addAll(files)))
  // The version in use stays until the user agrees to the new one: no skipWaiting here.
})

self.addEventListener('message', (event) => {
  if (event.data === 'replace') event.waitUntil(self.skipWaiting())
})

self.addEventListener('activate', (event) => {
  const clean = async () => {
    const old = (await caches.keys()).filter((key) => key.startsWith(prefix) && key !== name)
    await Promise.all(old.map((key) => caches.delete(key)))
    await self.clients.claim()
  }
  event.waitUntil(clean())
})

self.addEventListener('fetch', (event) => {
  const { origin, pathname } = new URL(event.request.url)
  const path = pathname === '/index.html' ? '/' : pathname
  if (event.request.method !== 'GET' || origin !== self.location.origin || !self.site.files.includes(path)) return
  const answer = async () => (await (await caches.open(name)).match(path)) ?? fetch(event.request)
  event.respondWith(answer())
})
