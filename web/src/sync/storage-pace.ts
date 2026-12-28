/** Below what has a proxy ban an address: 10 refusals in 10 minutes for the strictest one we know. */
const mostRefusals = 5
const refusalsMillis = 10 * 60_000
const leftAloneMillis = 15 * 60_000
/** Longer than most first answers: past it, the others are not kept waiting for one that a proxy holds back. */
const firstAnswerMillis = 5_000

/** Who answered: the storage, something else in its place, or nobody. */
export type Heard = 'storage' | 'another' | 'nobody'

/**
 * How often the address of the storage is asked, by all that asks it together, once something else answers there: a proxy that lets nobody in from this network, a page that asks to sign in.
 * It is left alone for 15 minutes then, or until `askAgain`, and never refuses more than 5 asks in 10 minutes. As long as nobody knows who answers, asks go one after the other.
 */
class StoragePace {
  /** When something else than the storage answered, the oldest first. */
  #refusals: number[] = []
  #closedAt: number | null = null
  /** The last answer was that of the storage. */
  #isKnown = false
  #underWay = 0
  readonly #waiting = new Set<() => void>()

  /** For how long nothing is to be asked, 0 when it may be. */
  get left(): number {
    const now = performance.now()
    this.#refusals = this.#refusals.filter((at) => now - at < refusalsMillis)
    const ofRefusals = this.#refusals.length < mostRefusals ? 0 : this.#refusals[0]! + refusalsMillis - now
    const ofClosing = this.#closedAt === null ? 0 : this.#closedAt + leftAloneMillis - now
    return Math.max(ofRefusals, ofClosing, 0)
  }

  /** The user asks, or this browser is on another network: the next ask is made at once, as far as the refusals of the last minutes allow it. */
  askAgain(): void {
    this.#closedAt = null
    this.#tell()
  }

  /** As if nothing was ever asked: for a test, whose clock is its own. */
  forget(): void {
    this.#refusals = []
    this.#closedAt = null
    this.#isKnown = false
    this.#underWay = 0
  }

  /** Waits until something may be asked. */
  async open(signal: AbortSignal): Promise<void> {
    while (this.left > 0) await this.#change(this.left, signal)
  }

  /** To be called before an ask: what it gives is to be told who answered, once. It is a number when nothing may be asked, that of the milliseconds it is to last. One that `isUrgent` waits for no first answer: the page may be gone by then. */
  begin(signal: AbortSignal, isUrgent: boolean): ((heard: Heard) => void) | number | Promise<((heard: Heard) => void) | number> {
    if (this.left > 0) return this.left
    return this.#hasRoom(isUrgent) ? this.#start() : this.#wait(signal)
  }

  async #wait(signal: AbortSignal): Promise<((heard: Heard) => void) | number> {
    const since = performance.now()
    while (true) {
      const slow = since + firstAnswerMillis - performance.now()
      await this.#change(slow > 0 ? slow : null, signal)
      if (this.left > 0) return this.left
      if (this.#hasRoom(performance.now() - since >= firstAnswerMillis)) return this.#start()
    }
  }

  /** Each ask under way may be one more refusal. */
  #hasRoom(isAnyway: boolean): boolean {
    return this.#underWay < (this.#isKnown || isAnyway ? mostRefusals - this.#refusals.length : 1)
  }

  #start(): (heard: Heard) => void {
    this.#underWay++
    let isTold = false
    return (heard) => {
      if (isTold) return
      isTold = true
      this.#underWay--
      if (heard === 'storage') this.#closedAt = null
      if (heard === 'another') this.#refusals.push((this.#closedAt = performance.now()))
      if (heard !== 'nobody') this.#isKnown = heard === 'storage'
      this.#tell()
    }
  }

  #tell(): void {
    for (const wake of [...this.#waiting]) wake()
  }

  /** Waits for something to change, for `millis` at most unless it is null. */
  #change(millis: number | null, signal: AbortSignal): Promise<void> {
    signal.throwIfAborted()
    return new Promise((resolve, reject) => {
      const end = (settle: () => void) => {
        clearTimeout(timer)
        this.#waiting.delete(wake)
        signal.removeEventListener('abort', leave)
        settle()
      }
      const wake = () => end(resolve)
      const leave = () => end(() => reject(signal.reason))
      const timer = millis === null ? undefined : setTimeout(wake, Math.ceil(millis))
      this.#waiting.add(wake)
      signal.addEventListener('abort', leave)
    })
  }
}

/** That of the one storage that this site asks. */
export const pace = new StoragePace()
