import { signal, type ReadonlySignal } from '@preact/signals'
import type { Identifier } from './crypto/identifier.ts'
import { done, inTransaction, type Stores } from './database.ts'
import { placeHere } from './device-store.ts'

const removalsName = 'removals'
const takenOutName = 'takenOutHere'

/** `leaving` are to leave the vault and have their place still. `takenOut` are all those that the user took out from here, until told what to do of whom each of them had let in. */
export type Removals = { leaving: ReadonlySet<Identifier>; takenOut: ReadonlySet<Identifier> }

const current = signal<Removals>({ leaving: new Set(), takenOut: new Set() })
/** As they were last read or changed by this page: `pendingRemovals` has it know those of another tab, or of before. */
export const removals: ReadonlySignal<Removals> = current

function tell(read: Removals): Removals {
  const areSame = (one: ReadonlySet<Identifier>, other: ReadonlySet<Identifier>) => one.size === other.size && [...one].every((device) => other.has(device))
  if (!areSame(read.leaving, current.value.leaving) || !areSame(read.takenOut, current.value.takenOut)) current.value = read
  return read
}

/**
 * The devices that the user takes out of the vault, until they are out of it. They are kept for neither a storage that does not answer nor the end of the page to have
 * the user believe that a lost device is out when it is not.
 */
export const pendingRemovals = async (): Promise<ReadonlySet<Identifier>> => tell(await inTransaction('readonly', ['device'], readAll)).leaving

/**
 * Adds `devices` of `vault` to them, but for this browser, which does not take itself out, and gives those that it added. Fails, with nothing kept, when this browser is not of
 * that vault, or not any more.
 */
export async function noteRemovals(vault: Identifier, devices: Iterable<Identifier>): Promise<Identifier[]> {
  const { read, noted } = await inTransaction('readwrite', ['device'], async (store) => {
    const here = await placeHere(store)
    if (here?.vault !== vault) throw new Error('this browser is of another vault')
    const noted = [...devices].filter((device) => device !== here.device)
    await addRemovals(store, noted)
    await keep(store, takenOutName, new Set([...(await readOf(store, takenOutName)), ...noted]))
    return { noted, read: await readAll(store) }
  })
  tell(read)
  return noted
}

/** Adds `devices` to those that leave, in the transaction that keeps the place of this browser: whoever calls it knows the vault. */
export const addRemovals = async (store: Stores, devices: Iterable<Identifier>): Promise<void> => keep(store, removalsName, new Set([...(await readOf(store, removalsName)), ...devices]))

/** Those of `devices` have no place in the vault any more. The user may have added others meanwhile. */
export const settleRemovals = (devices: ReadonlySet<Identifier>): Promise<void> => without(removalsName, devices)

/** The user looked at whom each of `devices` had let in. */
export const settleTakenOut = (devices: ReadonlySet<Identifier>): Promise<void> => without(takenOutName, devices)

const without = async (name: string, devices: ReadonlySet<Identifier>): Promise<void> =>
  void tell(
    await inTransaction('readwrite', ['device'], async (store) => {
      await keep(store, name, new Set([...(await readOf(store, name))].filter((device) => !devices.has(device))))
      return readAll(store)
    }),
  )

/** To be called in the transaction that gives up the place that this browser had: the user says again whom the next one is to be without. */
export async function forgetRemovals(store: Stores): Promise<void> {
  for (const name of [removalsName, takenOutName]) await done(store('device').delete(name))
}

const readOf = async (store: Stores, name: string): Promise<ReadonlySet<Identifier>> => (await done<ReadonlySet<Identifier> | undefined>(store('device').get(name))) ?? new Set()
const readAll = async (store: Stores): Promise<Removals> => ({ leaving: await readOf(store, removalsName), takenOut: await readOf(store, takenOutName) })

async function keep(store: Stores, name: string, devices: ReadonlySet<Identifier>): Promise<void> {
  if (devices.size === 0) await done(store('device').delete(name))
  else await done(store('device').put(devices, name))
}
