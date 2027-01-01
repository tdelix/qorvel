import type { Secret } from '../crypto/secret.ts'
import { mayPass, pause, shown } from './ask-until.ts'
import { pace } from './storage-pace.ts'
import { answerOf, refusalOf, requestOf, StorageRefusal } from './storage.ts'

const firstWaitMillis = 2_000
const longestWaitMillis = 120_000
/** The storage writes at least every 25 s: one that is silent for longer than this is gone, though nobody said so. */
const longestSilenceMillis = 70_000
/** Far more than any line the storage writes. */
const longestLine = 1_000
const known = new Set(['entries', 'snapshot', 'keyring'])

/**
 * Listens to the changes of a vault and calls `onChange` each time there may be something to read: at each change, and each time that it
 * begins to listen, since nothing was heard until then: it is not to throw. One stream at a time. It is closed while nobody sees the page, and opened again when
 * someone does. A storage that is away is asked again after 2 s, then twice as long each time up to 2 minutes, or when it says, and one that something else answers for once `pace` allows it. Any other refusal
 * ends it, and so does `signal`, that whoever leaves must give: it only ever ends by failing.
 */
export async function listen(path: string, token: Secret, onChange: () => void, signal: AbortSignal): Promise<never> {
  let wait = firstWaitMillis
  while (true) {
    await pace.open(signal)
    await shown(signal)
    let atLeast = 0
    const { end, lasted } = await readStream(path, token, onChange, signal)
    signal.throwIfAborted()
    if (end instanceof StorageRefusal) {
      if (!mayPass(end)) throw end
      atLeast = end.retryAfterSeconds * 1000
    } else if (end === 'hidden' || lasted > wait) {
      // One that is cut as soon as it opens, by a proxy for instance, is no better than a refusal.
      wait = firstWaitMillis
    }
    await pause(Math.max(wait, atLeast) + (Math.random() * wait) / 4, signal)
    wait = Math.min(wait * 2, longestWaitMillis)
  }
}

type End = 'hidden' | 'cut' | StorageRefusal

/** Reads one stream until it ends, and says why, the page being hidden, the storage refusing it or a cut, and how long it was open. */
async function readStream(path: string, token: Secret, onChange: () => void, signal: AbortSignal): Promise<{ end: End; lasted: number }> {
  const asked = requestOf({ method: 'GET', path, token })
  const controller = new AbortController()
  const stop = () => controller.abort()
  let end: 'hidden' | 'cut' = 'cut'
  let openedAt: number | null = null
  const ended = (why: End) => ({ end: why, lasted: openedAt === null ? 0 : Date.now() - openedAt })
  const look = () => {
    if (document.visibilityState === 'visible') return
    end = 'hidden'
    stop()
  }
  let timer = setTimeout(stop, longestSilenceMillis)
  signal.addEventListener('abort', stop)
  document.addEventListener('visibilitychange', look)
  try {
    const response = await answerOf(asked, [200], controller.signal)
    if (response.status !== 200) return ended(await refusalOf(response))
    openedAt = Date.now()
    onChange()
    const hear = eventReader(onChange)
    const reader = response.body!.getReader()
    while (true) {
      const { done, value } = await reader.read()
      if (done) return ended(end)
      clearTimeout(timer)
      timer = setTimeout(stop, longestSilenceMillis)
      hear(value)
    }
  } catch {
    // The browser's own error may quote the address.
    return ended(end)
  } finally {
    stop()
    clearTimeout(timer)
    signal.removeEventListener('abort', stop)
    document.removeEventListener('visibilitychange', look)
  }
}

/** Takes a stream of events piece by piece, cut anywhere, and calls `onChange` at the end of each event that tells a change. */
function eventReader(onChange: () => void): (piece: Uint8Array) => void {
  const decoder = new TextDecoder()
  let rest = ''
  let isChange = false
  return (piece) => {
    const lines = (rest + decoder.decode(piece, { stream: true })).split('\n')
    rest = lines.pop()!
    if (rest.length > longestLine) throw new RangeError('this is no stream of events')
    for (const line of lines.map((line) => line.replace(/\r$/, ''))) {
      if (line.startsWith('event:')) isChange = known.has(line.slice(6).trim())
      else if (line === '') {
        if (isChange) onChange()
        isChange = false
      }
    }
  }
}
