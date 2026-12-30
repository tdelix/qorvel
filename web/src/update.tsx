import { effect, signal } from '@preact/signals'
import { text } from './language.ts'
import { pace } from './sync/storage-pace.ts'
import { answerOf } from './sync/storage.ts'
import { isUnderWay } from './under-way.ts'

/** The new version, downloaded and waiting for a yes. */
const waiting = signal<ServiceWorker | null>(null)

/** The one of them that was given that yes. */
const replacing = signal<ServiceWorker | null>(null)

/** Another version took the place of the one that this page is of. */
const isFormer = signal(false)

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
    if (worker.state !== 'installed') return
    // Something was begun meanwhile: it is offered again after that.
    if (isUnderWay.value) replacing.value = null
    else location.reload()
  }, longestReplacing)
}

const workerPath = '/sw.js'

/** Whether the server of the site answers, asked at the pace of all that is asked of its address: `update` only says that it failed. */
async function isServerThere(): Promise<boolean> {
  try {
    return (await answerOf((signal) => fetch(workerPath, { cache: 'no-store', signal }), [200], AbortSignal.timeout(30_000))).ok
  } catch {
    return false
  }
}

/** What keeps the site in this browser. The one that is there already is asked for by the browser itself at each visit. */
async function keeper(serviceWorker: ServiceWorkerContainer): Promise<ServiceWorkerRegistration> {
  const kept = await serviceWorker.getRegistration()
  if (kept) {
    pace.noteVisit()
    return kept
  }
  await pace.open(new AbortController().signal)
  return serviceWorker.register(workerPath)
}

/** Keeps the site for when there is no network, and looks for a new version of it. */
export async function keepOffline(): Promise<void> {
  const { serviceWorker } = navigator
  // Some private windows have none.
  if (!serviceWorker) return
  let isReplacement = serviceWorker.controller !== null
  serviceWorker.addEventListener('controllerchange', () => {
    // Of a page that no version served, the first one to do so is another one when it was asked for there.
    if (isReplacement || replacing.value) isFormer.value = true
    isReplacement = true
  })
  // Every open tab starts again on the new version, as the files of the old one are gone: once nothing typed there is lost by it.
  effect(() => {
    if (isFormer.value && !isUnderWay.value) location.reload()
  })
  try {
    const registration = await keeper(serviceWorker)
    const offer = (worker: ServiceWorker | null) => {
      if (worker?.state === 'installed' && registration.active) waiting.value = worker
    }
    offer(registration.waiting)
    const follow = (worker: ServiceWorker | null) => worker?.addEventListener('statechange', () => offer(worker))
    follow(registration.installing)
    registration.addEventListener('updatefound', () => follow(registration.installing))
    // An installed site can stay open for weeks without loading its page again.
    document.addEventListener('visibilitychange', async () => {
      if (document.visibilityState === 'visible' && (await isServerThere())) registration.update().catch(() => {})
    })
  } catch (error) {
    // The site works all the same, with the network.
    console.warn('The site cannot be kept for offline use', error)
  }
}

export function UpdateOffer() {
  const worker = isUnderWay.value ? null : waiting.value
  const isReplacing = worker !== null && replacing.value === worker
  return (
    <div role="status">
      {worker && (
        <div class="toast">
          <span>{text('update_offer_title')}</span>
          <button type="button" disabled={isReplacing} onClick={() => replaceBy(worker)}>
            {text(isReplacing ? 'site_updating' : 'site_update')}
          </button>
          {!isReplacing && (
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
