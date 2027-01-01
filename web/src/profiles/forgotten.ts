import type { RecoveryPublicKeys } from '../crypto/keyring-body.ts'
import { haveSameKeys } from '../crypto/keyring.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { readRecoveryWords } from '../crypto/recovery-code.ts'
import { RecoveryKeys } from '../crypto/recovery-keys.ts'
import { done, inTransaction, type Stores } from '../database.ts'
import { openOwnDevice } from '../device-store.ts'
import { readSummary } from '../home/vault-summary.ts'
import { sending } from '../sync/sending.ts'
import { waitAfter } from './tries.ts'

// The 24 words of the vault in place of a forgotten PIN, as in the app (`WordsForPin`): they are held against the public keys of the vault that this browser has, with nothing asked of anybody, and
// nothing of the vault changes. They are kept nowhere.
//
// Wrong ones cost the wait of a wrong PIN, one for the whole browser whatever the profile. It is counted beside the keys of the vault: whoever clears what this site keeps loses the vault with it.
// The app counts it in the time since the device started; a page has the clock of the device alone, which whoever sets it forward gets past.

const triesName = 'wordsTries'
const outName = 'wordsOut'

/** `until` is when the next one is looked at, null when it is at once. Nothing of what was typed. */
type Tries = { wrong: number; until: number | null }

/** What is left of the wait. More than all of it means that the clock was set back: it starts again. Once over it is forgotten, for such a clock not to bring it back. In a transaction. */
async function leftOf(store: Stores, now: number): Promise<{ wrong: number; left: number }> {
  const { wrong, until } = (await done<Tries | undefined>(store('device').get(triesName))) ?? { wrong: 0, until: null }
  if (until === null) return { wrong, left: 0 }
  const end = Math.min(until, now + waitAfter(wrong))
  const isOver = end <= now
  if (isOver || end !== until) await keep(store, { wrong, until: isOver ? null : end })
  return { wrong, left: Math.max(0, end - now) }
}
const keep = async (store: Stores, tries: Tries): Promise<void> => void (await done(store('device').put(tries, triesName)))

/** How long no words are looked at, 0 when they are. */
export const wordsWaitLeft = (): Promise<number> => inTransaction('readwrite', ['device'], async (store) => (await leftOf(store, Date.now())).left)

/** Counts a try as wrong before its words are looked at: leaving the page meanwhile, or trying in several at once, gives no free one. */
const countTry = (): Promise<{ isWaiting: boolean; millis: number }> =>
  inTransaction('readwrite', ['device'], async (store) => {
    const now = Date.now()
    const { wrong, left } = await leftOf(store, now)
    if (left > 0) return { isWaiting: true, millis: left }
    const wait = waitAfter(wrong + 1)
    await keep(store, { wrong: wrong + 1, until: wait > 0 ? now + wait : null })
    return { isWaiting: false, millis: wait }
  })

/**
 * Whether the words may be asked for. `out`: this browser has no place in the vault any more, and would not be told of other words. `inPart`: what the others wrote is not all here. `none`: there
 * is no vault.
 */
export type WordsState = 'asked' | 'out' | 'inPart' | 'none'

export async function wordsState(): Promise<WordsState> {
  if (sending.value.problem === 'out' || (await inTransaction('readonly', ['device'], (store) => done(store('device').count(outName)))) > 0) return 'out'
  const summary = await readSummary()
  return !summary ? 'none' : summary.isMissing || summary.readAt === null ? 'inPart' : 'asked'
}

/** Remembers that the storage knows this browser no more, for a visit without a network, until it answers again. Gives what ends that. */
export function followPlace(): () => void {
  let known: boolean | null = null
  return sending.subscribe(({ isOpen, isRunning, problem, ended }) => {
    const isOut = problem === 'out'
    if (!isOut && (!isOpen || isRunning || ended === 0 || problem !== null)) return
    if (known === isOut) return
    known = isOut
    inTransaction('readwrite', ['device'], async (store) => {
      if (isOut) await done(store('device').put(true, outName))
      else await done(store('device').delete(outName))
    }).catch((error: unknown) => {
      known = null
      console.warn('Whether this browser has its place was not kept', error instanceof Error ? error.name : 'unknown')
    })
  })
}

/** That the words were given for the PIN of `profile`, and for nothing else: it opens no profile, and leaves none. It gives one new PIN, once, in the `visit` that they were asked for in. What it keeps of them is public. */
export class WordsPass {
  readonly profile: string
  readonly visit: number
  readonly #vault: Identifier
  readonly #recovery: RecoveryPublicKeys
  #isUsed = false

  constructor(profile: string, visit: number, vault: Identifier, recovery: RecoveryPublicKeys) {
    this.profile = profile
    this.visit = visit
    this.#vault = vault
    this.#recovery = recovery
  }

  /** Whether it is good still: the vault has the same words. It is not from then on. */
  use(vault: Identifier, recovery: RecoveryPublicKeys): boolean {
    const isGood = !this.#isUsed && vault === this.#vault && haveSameKeys(recovery, this.#recovery)
    this.#isUsed = true
    return isGood
  }
}

/** `wrong` says nothing more: neither whether the words go together, nor of which one it comes. `millis` is how long the next try waits, 0 when it does not; a `waiting` one was not looked at. */
export type WordsTried = { kind: 'right'; pass: WordsPass } | { kind: 'wrong' | 'waiting'; millis: number } | { kind: 'notAsked'; state: Exclude<WordsState, 'asked'> }

/** Whether `typed` are the words of the vault, for a new PIN of `profile` given in `visit`. */
export async function tryWords(profile: string, visit: number, typed: string): Promise<WordsTried> {
  const state = await wordsState()
  if (state !== 'asked') return { kind: 'notAsked', state }
  const { isWaiting, millis } = await countTry()
  if (isWaiting) return { kind: 'waiting', millis }
  const read = readRecoveryWords(typed)
  if (read.kind !== 'valid') return { kind: 'wrong', millis }
  const keys = new RecoveryKeys(read.entropy)
  read.entropy.close()
  try {
    const own = await openOwnDevice()
    if (!own) return { kind: 'notAsked', state: 'none' }
    own.keyring.close()
    const { vault, body } = own.keyring
    const given = keys.publicKeys()
    if (!haveSameKeys(given, body.recovery)) return { kind: 'wrong', millis }
    await inTransaction('readwrite', ['device'], (store) => done(store('device').delete(triesName)))
    return { kind: 'right', pass: new WordsPass(profile, visit, vault, given) }
  } finally {
    keys.close()
  }
}
