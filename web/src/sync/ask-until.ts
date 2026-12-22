import { StorageRefusal, StorageUnreachable } from './storage.ts'

const firstWaitMillis = 2_000
const longestWaitMillis = 120_000

/**
 * Asks until there is an answer, null meaning "not yet". Between two asks it waits, twice as long each time and a little more at random, as
 * the app does; longer if the storage says so. A storage that is down or overloaded is asked again; any other refusal ends it, and so does
 * `signal`, that whoever leaves the screen must give.
 */
export async function askUntil<Answer>(askOnce: () => Promise<Answer | null>, signal: AbortSignal): Promise<Answer> {
  for (let wait = firstWaitMillis; ; wait = Math.min(wait * 2, longestWaitMillis)) {
    signal.throwIfAborted()
    let atLeast = 0
    try {
      const answer = await askOnce()
      if (answer !== null) return answer
    } catch (error) {
      if (!mayPass(error)) throw error
      if (error instanceof StorageRefusal) atLeast = error.retryAfterSeconds * 1000
    }
    await pause(Math.max(wait, atLeast) + (Math.random() * wait) / 4, signal)
  }
}

const mayPass = (error: unknown): boolean => error instanceof StorageUnreachable || (error instanceof StorageRefusal && (error.status === 429 || error.status >= 500))

function pause(millis: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const leave = () => {
      clearTimeout(timer)
      reject(signal.reason)
    }
    const timer = setTimeout(() => {
      signal.removeEventListener('abort', leave)
      resolve()
    }, millis)
    if (signal.aborted) leave()
    else signal.addEventListener('abort', leave, { once: true })
  })
}
