import { signal } from '@preact/signals'
import { WrongClock } from '../clock.ts'
import { mayPass, millisAlone, pause, shown } from './ask-until.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { settleAsked } from '../refused-store.ts'
import { noteRemovals, pendingRemovals } from '../removal-store.ts'
import { exchange, type ExchangeStorage } from './exchange.ts'
import { pace } from './storage-pace.ts'
import { ForeignAnswer, StorageRefusal } from './storage.ts'
import type { VaultStorage } from './vault-storage.ts'

const firstWaitMillis = 2_000
const longestWaitMillis = 120_000
/** A gesture elsewhere may come in several pieces, each told apart. */
const gatherMillis = 500

/**
 * Why what waits did not leave. `away`: the storage does not answer, or asks to come back later. `full`: it takes nothing more, of this vault or of any.
 * `out`: this browser has no place in the vault any more, or nothing to ask the storage with.
 */
export type SendingProblem = 'away' | 'full' | 'clock' | 'out' | 'failed'

export type Sending = {
  /** Whether there is a storage to send to. */
  isOpen: boolean
  isRunning: boolean
  /** Of the last sending, null when it went to its end. */
  problem: SendingProblem | null
  /** How many ended, for whoever shows what waits to read it again. */
  ended: number
}
export const sending = signal<Sending>({ isOpen: false, isRunning: false, problem: null, ended: 0 })
/** How often something was written by what is over a page: what shows it reads it again at once, however long the storage takes. */
export const writtenOver = signal(0)
const change = (changed: Partial<Sending>) => void (sending.value = { ...sending.value, ...changed })

/** Whether the others hear of what was just changed here: at once, once the network is back, or not as things are. `out` ends all sending, and the rest may be put right. */
export function howTold(): 'everywhere' | 'later' | 'here' {
  const { isOpen, problem } = sending.value
  if (problem !== null && problem !== 'away') return 'here'
  return isOpen && problem === null ? 'everywhere' : 'later'
}

type Attachments = Pick<VaultStorage, 'vault' | 'attachment' | 'putAttachment' | 'dropAttachment'>
type OpenStorage = ExchangeStorage & Attachments & Pick<VaultStorage, 'listen'>

/** In the memory of this page alone, as the token that it asks with. */
let storage: OpenStorage | null = null
let running: Promise<void> | null = null
/** Something was asked for since the sending that runs began: it may have looked at what waits before. */
let isAskedAgain = false
/** Ends the wait of a storage that was away. */
let retry: AbortController | null = null
let wait = firstWaitMillis
/** Ends the listening to the storage that is open: it begins once that one answered. */
let listening: AbortController | null = null

/**
 * Sends to `opened` from now on, at once, each time the network comes back and each time that something changed there, as long as someone sees the page. Null stops it: whoever
 * gave the storage closes its token.
 */
export function openStorage(opened: OpenStorage | null): Promise<void> {
  stopFollowing()
  storage = opened
  wait = firstWaitMillis
  change({ isOpen: opened !== null, problem: null })
  if (opened) addEventListener('online', askAgain)
  else removeEventListener('online', askAgain)
  return sendChanges()
}

function stopFollowing(): void {
  listening?.abort()
  listening = null
}

/** Reads what the others change as it is told: what comes together, or while a sending runs, is read by one. */
function follow(opened: OpenStorage): void {
  const { signal } = (listening = new AbortController())
  let isHeard = false
  const readSoon = async () => {
    if (isHeard) return
    isHeard = true
    await pause(gatherMillis, signal)
    await running
    isHeard = false
    signal.throwIfAborted()
    // It is left alone until its time comes: that one reads all there is.
    if (retry && sending.value.problem === 'away') return
    await sendChanges()
  }
  const heard = () => void readSoon().catch(() => {})
  // It ended by itself: the storage has nothing for this browser any more, and asking it again is what tells why.
  opened.listen(heard, signal).catch(heard)
}

/** The vault is here, and this browser has nothing to ask its storage with any more. `openStorage` ends that. */
export const tellOut = (): void => change({ problem: 'out' })

/** Where the files go that the changes name, null when there is no storage to send to. */
export const attachments = (): Attachments | null => storage

/**
 * Brings this browser and the storage level, one sending at a time, and ends once that is tried. It never fails: `sending` tells what came of it. What did not
 * leave waits still. A storage that is away is asked again after 2 s, then twice as long each time up to 2 minutes, or when it says, while someone sees the page. Whatever
 * stopped it, so it is as long as a device is to be taken out.
 */
export function sendChanges(): Promise<void> {
  retry?.abort()
  retry = null
  isAskedAgain = true
  if (storage) running ??= send()
  return running ?? Promise.resolve()
}

/** As `sendChanges`, for the user who asks for it or on another network: a storage that something else answered for is asked at once too. */
export function askAgain(): Promise<void> {
  pace.askAgain()
  return sendChanges()
}

/**
 * Takes `devices` out of `vault`: they read nothing of what is sent from then on, whether it was changed before or after. It ends once that is kept, and is tried at once: it may be done by a
 * later exchange, at another visit if need be, and `removals` tells those that have their place still. Fails when this browser is not of that vault any more.
 */
export async function revoke(vault: Identifier, devices: Iterable<Identifier>): Promise<void> {
  const asked = storage?.vault === vault ? storage : null
  const noted = await noteRemovals(vault, devices, asked !== null)
  // Nobody waits here for the storage to be worth asking again.
  pace.askAgain()
  // Without waiting for the exchange that may be under way. Whatever becomes of it, the next one asks the same first.
  if (asked) for (const device of noted) void settleAsked(vault, [device], asked.dropDevice(device)).catch(() => {})
  void sendChanges()
}

async function send(): Promise<void> {
  change({ isRunning: true })
  let error: unknown = null
  let isToEnd = false
  let retryIn: number | undefined
  while (isAskedAgain && storage) {
    isAskedAgain = false
    const asked: ExchangeStorage = storage
    ;({ error, retryIn } = await outcomeOf(asked))
    // What came of a storage that is not the one any more is no matter.
    if (storage !== asked) [error, retryIn] = [null, undefined]
    // The user believes that a device is out, or soon is: nothing but its leaving ends that.
    isToEnd = error !== null && problemOf(error) !== 'out' && (await isAnyToLeave())
  }
  // At once: what is asked for from here on is for the next one.
  running = null
  const problem = error === null ? null : problemOf(error)
  change({ isRunning: false, problem, ended: sending.value.ended + 1 })
  if (problem === 'out') stopFollowing()
  else if (storage && !listening && problem !== 'away') follow(storage)
  if (error !== null && (isToEnd || mayPass(error))) retryLater(error instanceof ForeignAnswer ? pace.left : millisAlone(error))
  else {
    wait = firstWaitMillis
    // All that waits left: what is still to be done is for the devices that will join.
    if (retryIn !== undefined) retryLater(retryIn)
  }
}

const isAnyToLeave = (): Promise<boolean> => pendingRemovals().then(({ size }) => size > 0, () => false)

/** At once when the storage answers something else meanwhile, after another one did in its place. */
function retryLater(atLeast: number): void {
  const { signal } = (retry = new AbortController())
  const millis = Math.max(wait, atLeast) + (Math.random() * wait) / 4
  wait = Math.min(wait * 2, longestWaitMillis)
  pause(millis, signal, (done) => pace.onAnswered(done))
    .then(() => shown(signal))
    .then(sendChanges, () => {})
}

class LeftOut extends Error {
  override readonly name = 'LeftOut'

  constructor() {
    super('this device has no place in the vault any more')
  }
}

/** `error` is null when all went. `retryIn` as the exchange says it. */
async function outcomeOf(storage: ExchangeStorage): Promise<{ error: unknown; retryIn?: number | undefined }> {
  try {
    const { issue, retryIn } = await exchange(storage)
    if (issue?.kind === 'leftOut') return { error: new LeftOut() }
    return { error: issue ? new Error('the keyring in force cannot be followed') : null, retryIn }
  } catch (error) {
    return { error }
  }
}

export function problemOf(error: unknown): SendingProblem {
  if (error instanceof WrongClock) return 'clock'
  if (error instanceof LeftOut || (error instanceof StorageRefusal && error.is(401, 'token_invalid'))) return 'out'
  if (error instanceof StorageRefusal && (error.is(413, 'quota_exceeded') || error.is(507, 'storage_full'))) return 'full'
  return mayPass(error) ? 'away' : 'failed'
}
