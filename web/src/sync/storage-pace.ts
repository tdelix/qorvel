import { forgetChoices, readChoice, saveChoice } from '../saved.ts'

/** Below what has a proxy ban an address: 10 refusals in 10 minutes for the strictest one we know. */
const mostRefusals = 5
/** With what the browser asked by itself. What is left below 10 is for what it asks unseen, the icons for instance. */
const mostWithVisits = 8
const refusalsMillis = 10 * 60_000
const leftAloneMillis = 15 * 60_000
/** Longer than most first answers: past it, the others are not kept waiting for one that a proxy holds back. */
const firstAnswerMillis = 5_000
/** How long an ask counts as a refusal when nobody was there to hear its answer, the page being gone. */
const unheardMillis = 60_000
/** A timer may stop while the device sleeps: what is to come is looked at again this often. */
const longestTimerMillis = 30_000

/** Who answered: the storage, something else in its place, or nobody. */
export type Heard = 'storage' | 'another' | 'nobody'

/** The key it is kept under, and the name of the lock. */
const name = 'storage-pace'

/** What the tabs and the visits have in common, by the clock of this device, the oldest first. */
type Kept = {
  /** When something else than the storage answered. */
  refusals: number[]
  /** When the browser asked the same address by itself, and was refused too. */
  visits: number[]
  /** When what is under way began, as long as nobody knows who answers. */
  asks: number[]
  closedAt: number | null
  /** The last answer was not that of the storage. */
  isRefused: boolean
}
const nothing = (): Kept => ({ refusals: [], visits: [], asks: [], closedAt: null, isRefused: false })

/** What `text` holds, as of `now`. A time that is yet to come is of a clock that was put back: it is taken for now, so that it ends. */
function readKept(text: string | null, now: number): Kept {
  try {
    const kept = { ...nothing(), ...(JSON.parse(text ?? '{}') as Partial<Kept>) }
    const past = (times: unknown, millis: number) => (Array.isArray(times) ? times.filter((at) => typeof at === 'number').map((at) => Math.min(at, now)).filter((at) => now - at < millis) : [])
    return {
      refusals: past(kept.refusals, refusalsMillis),
      visits: past(kept.visits, refusalsMillis),
      asks: past(kept.asks, unheardMillis),
      closedAt: past([kept.closedAt], leftAloneMillis)[0] ?? null,
      isRefused: kept.isRefused === true,
    }
  } catch {
    return nothing()
  }
}

/**
 * How often the address of the storage is asked, by all the tabs and all the visits together, once something else answers there: a proxy that lets nobody in from this network, a page that asks to sign in.
 * It is left alone for 15 minutes then, or until `askAgain`, and never refuses more than 5 asks in 10 minutes. As long as nobody knows who answers, asks go one after the other.
 * In a browser that keeps nothing, it is so for this page alone.
 */
class StoragePace {
  /** What was written last: all there is when the browser keeps nothing. */
  #written: string | null = null
  #isUnkept = false
  /** When the storage last answered this page, null when nothing says that it would again. */
  #knownAt: number | null = null
  #underWay = 0
  readonly #waiting = new Set<() => void>()
  readonly #hear = (event: StorageEvent) => event.key === `qorvel.${name}` && this.#tell()

  #read(): Kept {
    const now = Date.now()
    const text = this.#isUnkept ? this.#written : readChoice(name)
    const kept = readKept(text, now)
    // A time put right is so for good: read later, it would never be of the past.
    if (text !== null && text !== textOf(kept)) this.#write(kept)
    return kept
  }

  #write(kept: Kept): void {
    const text = textOf(kept)
    this.#written = text
    if (text === null) forgetChoices([name])
    else saveChoice(name, text)
    this.#isUnkept = readChoice(name) !== text
  }

  #change(change: (kept: Kept) => void): void {
    const kept = this.#read()
    change(kept)
    this.#write(kept)
    this.#tell()
  }

  /** For how long nothing is to be asked, 0 when it may be. */
  get left(): number {
    const { refusals, visits, closedAt } = this.#read()
    const now = Date.now()
    /** Until fewer than `most` of `times` are of the last minutes. */
    const until = (times: number[], most: number) => (times.length < most ? 0 : times[times.length - most]! + refusalsMillis - now)
    const all = [...refusals, ...visits].sort((one, other) => one - other)
    return Math.max(until(refusals, mostRefusals), until(all, mostWithVisits), closedAt === null ? 0 : closedAt + leftAloneMillis - now, 0)
  }

  /** The last answer was that of something else, in this tab or in another one. */
  get isRefused(): boolean {
    return this.#read().isRefused
  }

  /** The user asks, or this browser is on another network: the next ask is made at once, as far as the refusals of the last minutes allow it. */
  askAgain(): void {
    this.#knownAt = null
    this.#change((kept) => (kept.closedAt = null))
  }

  /** The browser asks the server by itself at each visit whether the site changed: it is refused as any other then. */
  noteVisit(): void {
    if (this.isRefused) this.#change((kept) => kept.visits.push(Date.now()))
  }

  /** As if nothing was ever asked: for a test, whose clock is its own. */
  forget(): void {
    this.#write(nothing())
    this.#knownAt = null
    this.#underWay = 0
  }

  /** Waits until something may be asked. */
  async open(signal: AbortSignal): Promise<void> {
    for (let left = this.left; left > 0; left = this.left) await this.#changed(left, signal)
  }

  /** Calls `done` once the storage answers again after something else did, whoever asked it. What it gives undoes that. */
  onAnswered(done: () => void): () => void {
    let wasRefused = this.isRefused
    const look = () => {
      const { isRefused } = this
      if (wasRefused && !isRefused) done()
      wasRefused = isRefused
    }
    return this.#listen(look)
  }

  /** To be called before an ask: what it gives is to be told who answered, once. It is a number when nothing may be asked, that of the milliseconds it is to last. One that `isUrgent` waits for no first answer: the page may be gone by then. */
  begin(signal: AbortSignal, isUrgent: boolean): ((heard: Heard) => void) | number | Promise<((heard: Heard) => void) | number> {
    const { left } = this
    if (left > 0) return left
    return (isUrgent || this.#isKnown()) && this.#hasRoom() ? this.#start() : this.#wait(signal)
  }

  async #wait(signal: AbortSignal): Promise<((heard: Heard) => void) | number> {
    const since = Date.now()
    if (!this.#isKnown()) {
      const begun = await this.#alone(signal)
      if (begun !== null) return begun
    }
    while (true) {
      const { left } = this
      if (left > 0) return left
      if ((this.#isKnown() || Date.now() - since >= firstAnswerMillis) && this.#hasRoom()) return this.#start()
      await this.#changed(firstAnswerMillis, signal)
    }
  }

  /** Waits for its turn among all the tabs, which it keeps until somebody answered or for as long as a first answer may take. Null when its turn did not come by then. */
  async #alone(signal: AbortSignal): Promise<((heard: Heard) => void) | number | null> {
    const waited = new AbortController()
    const stop = () => waited.abort()
    const timer = setTimeout(stop, firstAnswerMillis)
    signal.addEventListener('abort', stop)
    try {
      return await new Promise((resolve, reject) => {
        const act = async () => {
          clearTimeout(timer)
          const { left } = this
          if (left > 0) return resolve(left)
          if (!this.#hasRoom()) return resolve(null)
          // Those that come next have no need to wait once it is known.
          if (this.#isKnown()) return resolve(this.#start())
          await new Promise<void>((over) => {
            const late = setTimeout(over, firstAnswerMillis)
            const tell = this.#start()
            resolve((heard) => {
              tell(heard)
              clearTimeout(late)
              over()
            })
          })
        }
        navigator.locks.request(`qorvel.${name}`, { signal: waited.signal }, act).catch(reject)
      })
    } catch (error) {
      signal.throwIfAborted()
      if (waited.signal.aborted) return null
      throw error
    } finally {
      clearTimeout(timer)
      signal.removeEventListener('abort', stop)
    }
  }

  /** The storage answered this page, and nothing else answered any other since. */
  #isKnown(): boolean {
    return this.#knownAt !== null && !this.isRefused
  }

  /** Each ask under way may be one more refusal. */
  #hasRoom(): boolean {
    const { refusals, asks } = this.#read()
    return refusals.length + Math.max(asks.length, this.#underWay) < mostRefusals
  }

  #start(): (heard: Heard) => void {
    // At home, where the storage answers, nothing is written.
    const startedAt = this.#isKnown() ? null : Date.now()
    if (startedAt !== null) this.#change((kept) => kept.asks.push(startedAt))
    this.#underWay++
    let isTold = false
    return (heard) => {
      if (isTold) return
      isTold = true
      this.#underWay--
      if (heard === 'storage') this.#knownAt = Date.now()
      if (heard === 'another') this.#knownAt = null
      const { isRefused, closedAt } = this.#read()
      if (heard !== 'another' && startedAt === null && !isRefused && closedAt === null) return this.#tell()
      this.#change((kept) => {
        const index = startedAt === null ? -1 : kept.asks.indexOf(startedAt)
        if (index >= 0) kept.asks.splice(index, 1)
        if (heard === 'nobody') return
        kept.isRefused = heard === 'another'
        kept.closedAt = heard === 'another' ? Date.now() : null
        if (heard === 'another') kept.refusals.push(Date.now())
        else kept.visits = []
      })
    }
  }

  #tell(): void {
    for (const wake of [...this.#waiting]) wake()
  }

  /** Calls `wake` each time that something changes, in this tab or in another one, until what it gives is called. */
  #listen(wake: () => void): () => void {
    // The window of a test may have none.
    if (this.#waiting.size === 0) globalThis.addEventListener?.('storage', this.#hear)
    this.#waiting.add(wake)
    return () => {
      this.#waiting.delete(wake)
      if (this.#waiting.size === 0) globalThis.removeEventListener?.('storage', this.#hear)
    }
  }

  /** Waits for something to change, for `millis` at most, or less. */
  #changed(millis: number, signal: AbortSignal): Promise<void> {
    signal.throwIfAborted()
    return new Promise((resolve, reject) => {
      const end = (settle: () => void) => {
        clearTimeout(timer)
        unlisten()
        signal.removeEventListener('abort', leave)
        settle()
      }
      const wake = () => end(resolve)
      const leave = () => end(() => reject(signal.reason))
      const timer = setTimeout(wake, Math.min(Math.ceil(millis), longestTimerMillis))
      const unlisten = this.#listen(wake)
      signal.addEventListener('abort', leave)
    })
  }
}

/** Null when there is nothing to keep. */
function textOf(kept: Kept): string | null {
  const text = JSON.stringify(kept)
  return text === JSON.stringify(nothing()) ? null : text
}

/** That of the one storage that this site asks. */
export const pace = new StoragePace()
