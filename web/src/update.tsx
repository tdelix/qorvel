import { signal } from '@preact/signals'
import { text } from './language.ts'

/** The new version, downloaded and waiting for a yes. */
const waiting = signal<ServiceWorker | null>(null)

/** The one of them that was given that yes. */
const replacing = signal<ServiceWorker | null>(null)

/** How long the version in use has, in milliseconds, to end what it does. */
const longestReplacing = 2500

/**
 * Has `worker` take the place of the version in use. A request made just as that one stops has it start again, and Chromium then forgets that another one waits: only a page that
 * leaves reminds it. This one starts again once for each yes, no more: a request without an answer holds the version in use whatever the page does, and the offer is then shown again.
 */
function replaceBy(worker: ServiceWorker): void {
  replacing.value = worker
  worker.postMessage('replace')
  setTimeout(() => {
    if (worker.state === 'installed') location.reload()
  }, longestReplacing)
}

/** Keeps the site for when there is no network, and looks for a new version of it. */
export async function keepOffline(): Promise<void> {
  const { serviceWorker } = navigator
  // Some private windows have none.
  if (!serviceWorker) return
  let isReplacement = serviceWorker.controller !== null
  serviceWorker.addEventListener('controllerchange', () => {
    // Every open tab starts again on the new version: the files of the old one are gone.
    if (isReplacement) location.reload()
    isReplacement = true
  })
  try {
    const registration = await serviceWorker.register('/sw.js')
    const offer = (worker: ServiceWorker | null) => {
      if (worker?.state === 'installed' && registration.active) waiting.value = worker
    }
    offer(registration.waiting)
    const follow = (worker: ServiceWorker | null) => worker?.addEventListener('statechange', () => offer(worker))
    follow(registration.installing)
    registration.addEventListener('updatefound', () => follow(registration.installing))
    // An installed site can stay open for weeks without loading its page again.
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible') registration.update().catch(() => {})
    })
  } catch (error) {
    // The site works all the same, with the network.
    console.warn('The site cannot be kept for offline use', error)
  }
}

export function UpdateOffer() {
  const worker = waiting.value
  const isUnderWay = worker !== null && replacing.value === worker
  return (
    <div role="status">
      {worker && (
        <div class="toast">
          <span>{text('update_offer_title')}</span>
          <button type="button" disabled={isUnderWay} onClick={() => replaceBy(worker)}>
            {text(isUnderWay ? 'site_updating' : 'site_update')}
          </button>
          {!isUnderWay && (
            <button
              type="button"
              onClick={() => {
                waiting.value = null
              }}
            >
              {text('update_later')}
            </button>
          )}
        </div>
      )}
    </div>
  )
}
