import type { Identifier } from './crypto/identifier.ts'
import { done, inTransaction, type Stores } from './database.ts'
import { isOfNames } from './devices/confirmed.ts'
import { mayPass } from './sync/ask-until.ts'
import { ForeignAnswer, StorageRefusal } from './sync/storage.ts'

const refusedName = 'refused'

type Names = ReadonlySet<Identifier>
/**
 * The devices that the storage refuses, `sure` as it said so, and those that `maybe` it does: it was asked to, and its answer did not come. That is for good: with their place or not, they
 * exchange nothing until they are added again, under another identifier.
 */
export type Refused = { sure: Names; maybe: Names }
export const noneRefused: Refused = { sure: new Set(), maybe: new Set() }

/** Those of `vault`. */
export async function refusedOf(store: Stores, vault: Identifier): Promise<Refused> {
  const { sure, maybe } = await read(store, vault)
  return { sure, maybe: new Set(maybe.keys()) }
}

/** What is on the disk: each of `maybe` with how many times the storage was asked without telling what it did, by this page or another one. */
type Kept = { sure: Names; maybe: ReadonlyMap<Identifier, number> }

/** Without what cannot be read of it. */
async function read(store: Stores, vault: Identifier): Promise<Kept> {
  const kept = await done<Partial<Kept & { vault: Identifier }> | undefined>(store('device').get(refusedName))
  if (kept?.vault !== vault) return { sure: new Set(), maybe: new Map() }
  const { sure, maybe } = kept
  return { sure: isOfNames(sure) ? sure : new Set(), maybe: maybe instanceof Map ? maybe : new Map() }
}

export const refusedBy = (vault: Identifier): Promise<Refused> => inTransaction('readonly', ['device'], (store) => refusedOf(store, vault))

/** The storage of `vault` refuses `devices`. */
export const noteRefused = (vault: Identifier, devices: Iterable<Identifier>): Promise<void> => inTransaction('readwrite', ['device'], (store) => settle(store, vault, [...devices], true))

/** The storage of `vault` is about to be asked to refuse `devices`: `settleAsked` is to tell what came of it. */
export async function noteAsked(store: Stores, vault: Identifier, devices: Iterable<Identifier>): Promise<void> {
  const { sure, maybe } = await read(store, vault)
  const asked = [...devices].filter((device) => !sure.has(device))
  if (asked.length > 0) await keep(store, vault, { sure, maybe: new Map([...maybe, ...asked.map((device) => [device, (maybe.get(device) ?? 0) + 1] as const)]) })
}

/**
 * Keeps what comes of `asking`, by which the storage of `vault` is to refuse `devices`, as `noteAsked` told, and gives it. Nothing is kept of a storage that says that it did nothing, by an error
 * or by an answer that is not `isDone`. One that does not answer may have done so, now or before.
 */
export async function settleAsked<Answer>(vault: Identifier, devices: readonly Identifier[], asking: Promise<Answer>, isDone: (answer: Answer) => boolean = () => true): Promise<Answer> {
  const tell = (isRefused: boolean) => orWarned((store) => settle(store, vault, devices, isRefused))
  try {
    const answer = await asking
    await tell(isDone(answer))
    return answer
  } catch (error) {
    if (isNothingDone(error)) await tell(false)
    throw error
  }
}

/** Does `ask`, by which the storage of `vault` is to refuse `devices`, and keeps what comes of it past the end of the page: whoever keeps one of them after all is told. A disk that fails does not stop it. */
export async function askToRefuse<Answer>(vault: Identifier, devices: Iterable<Identifier>, ask: () => Promise<Answer>, isDone?: (answer: Answer) => boolean): Promise<Answer> {
  const names = [...devices]
  if (names.length === 0) return ask()
  await orWarned((store) => noteAsked(store, vault, names))
  return settleAsked(vault, names, ask(), isDone)
}

const orWarned = (write: (store: Stores) => Promise<void>): Promise<void> =>
  inTransaction('readwrite', ['device'], write).catch((error: unknown) => console.warn('What the storage refuses was not kept', error instanceof Error ? error.name : error))

/** Something else answered in the place of the storage, or it refused to. */
const isNothingDone = (error: unknown) => error instanceof ForeignAnswer || (error instanceof StorageRefusal && error.status >= 400 && !mayPass(error))

/** One ask is answered: those that were made besides and that nobody answered may have done it still. */
async function settle(store: Stores, vault: Identifier, devices: readonly Identifier[], isRefused: boolean): Promise<void> {
  const { sure, maybe } = await read(store, vault)
  if (isRefused && devices.every((device) => sure.has(device))) return
  const left = [...maybe].flatMap(([device, times]) => (!devices.includes(device) ? [[device, times] as const] : isRefused || times <= 1 ? [] : [[device, times - 1] as const]))
  await keep(store, vault, { sure: isRefused ? new Set([...sure, ...devices]) : sure, maybe: new Map(left) })
}

async function keep(store: Stores, vault: Identifier, { sure, maybe }: Kept): Promise<void> {
  if (sure.size + maybe.size === 0) await done(store('device').delete(refusedName))
  else await done(store('device').put({ vault, sure, maybe }, refusedName))
}
