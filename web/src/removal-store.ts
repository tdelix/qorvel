import { signal, type ReadonlySignal } from '@preact/signals'
import type { Identifier } from './crypto/identifier.ts'
import { done, inTransaction, type Stores } from './database.ts'
import { placeHere } from './device-store.ts'

const removalsName = 'removals'
const takenOutName = 'takenOutHere'

/** Those that the user took out from here, each with the ones it had let in that the user keeps. Another one may come to be known of later. */
export type TakenOut = ReadonlyMap<Identifier, ReadonlySet<Identifier>>

/** `leaving` are to leave the vault and have their place still. */
export type Removals = { leaving: ReadonlySet<Identifier>; takenOut: TakenOut }

const current = signal<Removals>({ leaving: new Set(), takenOut: new Map() })
/** As they were last read or changed by this page: `pendingRemovals` has it know those of another tab, or of before. */
export const removals: ReadonlySignal<Removals> = current

const namesIn = ({ takenOut }: Removals): ReadonlySet<string> => new Set([...takenOut].flatMap(([device, kept]) => [device, ...[...kept].map((guest) => `${device} ${guest}`)]))

function tell(read: Removals): Removals {
  const areSame = (one: ReadonlySet<string>, other: ReadonlySet<string>) => one.size === other.size && [...one].every((device) => other.has(device))
  if (!areSame(read.leaving, current.value.leaving) || !areSame(namesIn(read), namesIn(current.value))) current.value = read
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
    // Whoever takes one out again is asked again.
    await keepTakenOut(store, new Map([...(await readTakenOut(store)), ...noted.map((device) => [device, new Set<Identifier>()] as const)]))
    return { noted, read: await readAll(store) }
  })
  tell(read)
  return noted
}

/** Adds `devices` to those that leave, in the transaction that keeps the place of this browser: whoever calls it knows the vault. */
export const addRemovals = async (store: Stores, devices: Iterable<Identifier>): Promise<void> => keep(store, removalsName, new Set([...(await readOf(store, removalsName)), ...devices]))

/** Those of `devices` have no place in the vault any more. The user may have added others meanwhile. */
export const settleRemovals = async (devices: ReadonlySet<Identifier>): Promise<void> =>
  void tell(
    await inTransaction('readwrite', ['device'], async (store) => {
      await keep(store, removalsName, new Set([...(await readOf(store, removalsName))].filter((device) => !devices.has(device))))
      return readAll(store)
    }),
  )

/** The user keeps those that each device of `answered` had let in. */
export const keepGuests = async (answered: TakenOut): Promise<void> =>
  void tell(
    await inTransaction('readwrite', ['device'], async (store) => {
      const kept = [...(await readTakenOut(store))].map(([device, guests]) => [device, new Set([...guests, ...(answered.get(device) ?? [])])] as const)
      await keepTakenOut(store, new Map(kept))
      return readAll(store)
    }),
  )

/** To be called in the transaction that gives up the place that this browser had: the user says again whom the next one is to be without. */
export async function forgetRemovals(store: Stores): Promise<void> {
  for (const name of [removalsName, takenOutName]) await done(store('device').delete(name))
}

const readOf = async (store: Stores, name: string): Promise<ReadonlySet<Identifier>> => (await done<ReadonlySet<Identifier> | undefined>(store('device').get(name))) ?? new Set()
const readAll = async (store: Stores): Promise<Removals> => ({ leaving: await readOf(store, removalsName), takenOut: await readTakenOut(store) })
const readTakenOut = async (store: Stores): Promise<TakenOut> => (await done<TakenOut | undefined>(store('device').get(takenOutName))) ?? new Map()
const keepTakenOut = async (store: Stores, takenOut: TakenOut): Promise<void> => void (takenOut.size > 0 && (await done(store('device').put(takenOut, takenOutName))))

async function keep(store: Stores, name: string, devices: ReadonlySet<Identifier>): Promise<void> {
  if (devices.size === 0) await done(store('device').delete(name))
  else await done(store('device').put(devices, name))
}
