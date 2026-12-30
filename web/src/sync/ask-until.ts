import { ForeignAnswer, StorageRefusal, StorageUnreachable } from './storage.ts'

const firstWaitMillis = 2_000
/** With what is added at random, 5 s: whoever validates on the other device does not wait here. */
const longestWaitMillis = 4_000
const longestWaitWhenDownMillis = 120_000

/**
 * Asks until there is an answer, null meaning "not yet". Never two asks at once: each waits for the end of the one before, then for 2 to
 * 5 s. A storage that is down or overloaded is left alone for longer, twice as long each time up to 2 minutes, or for as long as it says.
 * Something else that answers in its place ends it, as any other refusal does, and so does `signal`, that whoever leaves the screen must give. A page that nobody sees asks nothing.
 */
export async function askUntil<Answer>(askOnce: () => Promise<Answer | null>, signal: AbortSignal): Promise<Answer> {
  let [wait, waitWhenDown] = [firstWaitMillis, firstWaitMillis]
  while (true) {
    await shown(signal)
    let next: number
    let atLeast = 0
    try {
      const answer = await askOnce()
      if (answer !== null) return answer
      next = wait
      wait = Math.min(wait * 2, longestWaitMillis)
      waitWhenDown = firstWaitMillis
    } catch (error) {
      if (!mayPass(error) || error instanceof ForeignAnswer) throw error
      atLeast = millisAlone(error)
      next = waitWhenDown
      waitWhenDown = Math.min(waitWhenDown * 2, longestWaitWhenDownMillis)
    }
    await pause(Math.max(next, atLeast) + (Math.random() * next) / 4, signal)
  }
}

/** Whether to ask again later may do: the storage is away or overloaded. */
export const mayPass = (error: unknown): boolean => error instanceof StorageUnreachable || (error instanceof StorageRefusal && (error.status === 429 || error.status >= 500))

/** For how long whoever failed so asks to be left alone, or is to be. */
export const millisAlone = (error: unknown): number => (error instanceof StorageRefusal || error instanceof StorageUnreachable ? error.retryAfterSeconds * 1000 : 0)

/** Waits until `begin` calls `done`, or fails with the reason of `signal`. What `begin` gives undoes what it did. */
function waitFor(signal: AbortSignal, begin: (done: () => void) => () => void): Promise<void> {
  signal.throwIfAborted()
  return new Promise((resolve, reject) => {
    const end = (settle: () => void) => {
      undo()
      signal.removeEventListener('abort', leave)
      settle()
    }
    const leave = () => end(() => reject(signal.reason))
    const undo = begin(() => end(resolve))
    signal.addEventListener('abort', leave)
  })
}

/** A timer may stand still while the device sleeps: the time that went by is looked at this often. */
const longestTimerMillis = 30_000

/** Waits for `millis`, or less when `orUntil` calls what it is given; what that one gives undoes what it did. */
export const pause = (millis: number, signal: AbortSignal, orUntil?: (done: () => void) => () => void): Promise<void> =>
  waitFor(signal, (done) => {
    let timer: ReturnType<typeof setTimeout>
    const waitOn = (left: number) => {
      const slice = Math.min(left, longestTimerMillis)
      const since = Date.now()
      // The clock may be put back meanwhile: what the timer took went by all the same.
      timer = setTimeout(() => (left > slice && Date.now() - since < left ? waitOn(left - Math.max(slice, Date.now() - since)) : done()), slice)
    }
    waitOn(millis)
    const undo = orUntil?.(done)
    return () => {
      clearTimeout(timer)
      undo?.()
    }
  })

/** Waits until someone sees the page. */
export async function shown(signal: AbortSignal): Promise<void> {
  signal.throwIfAborted()
  if (document.visibilityState === 'visible') return
  await waitFor(signal, (done) => {
    const look = () => document.visibilityState === 'visible' && done()
    document.addEventListener('visibilitychange', look)
    return () => document.removeEventListener('visibilitychange', look)
  })
}
