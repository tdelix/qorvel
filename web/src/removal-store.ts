import { signal, type ReadonlySignal } from '@preact/signals'
import type { Identifier } from './crypto/identifier.ts'
import { done, inTransaction, type Stores } from './database.ts'
import { placeHere } from './device-store.ts'
import { guestsKept, isOfNames, type Confirmed } from './devices/confirmed.ts'

const removalsName = 'removals'
const takenOutName = 'takenOutHere'
const cutName = 'cutOff'

/** Those that the storage was about to refuse, and those that the user said to keep. */
type Cut = { devices: ReadonlySet<Identifier>; confirmed: Confirmed }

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
    await noteTakenOut(store, noted)
    return { noted, read: await readAll(store) }
  })
  tell(read)
  return noted
}

/** Has the user be asked about those that `devices` had let in, once they are out, but for those that a yes was said of as guests, whoever let them in, now or before. */
export async function noteTakenOut(store: Stores, devices: Iterable<Identifier>, confirmed: Confirmed = new Set()): Promise<void> {
  // Whoever takes one out again is asked again.
  const all = new Map([...(await readTakenOut(store)), ...[...devices].map((device) => [device, new Set<Identifier>()] as const)])
  await keepTakenOut(store, new Map([...all].map(([device, kept]) => [device, new Set([...kept, ...guestsKept(confirmed)])] as const)))
}

/**
 * Keeps that the storage of `vault` is about to refuse `devices`, before it hears of it: they have their place still, and lose it whatever stops this page. No exchange looks at them: they are to
 * leave by the hand of whoever asked, until `takeUpCut`. They take the place of `former`, that the same page noted before. Fails, with nothing kept, when this browser is not of that vault any more.
 */
export const noteCut = (vault: Identifier, { devices, confirmed }: Cut, former: ReadonlySet<Identifier> = new Set()): Promise<void> =>
  inTransaction('readwrite', ['device'], async (store) => {
    if ((await placeHere(store))?.vault !== vault) throw new Error('this browser is of another vault')
    const kept = await readCut(store)
    await keepCut(store, { devices: new Set([...[...kept.devices].filter((device) => !former.has(device)), ...devices]), confirmed: new Set([...kept.confirmed, ...confirmed]) })
  })

/** The storage refused none of `devices` after all, or they are out: `areOut`. */
export const settleCut = async ({ devices, confirmed }: Cut, areOut: boolean): Promise<void> =>
  void tell(
    await inTransaction('readwrite', ['device'], async (store) => {
      const former = await readCut(store)
      await keepCut(store, { ...former, devices: new Set([...former.devices].filter((device) => !devices.has(device))) })
      if (areOut) await noteTakenOut(store, devices, confirmed)
      return readAll(store)
    }),
  )

/** Has the next exchange take out those that nobody goes on with any more, of `asked` when it is given. False when there is none. */
export async function takeUpCut(asked?: ReadonlySet<Identifier>): Promise<boolean> {
  const { read, isAny } = await inTransaction('readwrite', ['device'], async (store) => {
    const cut = await readCut(store)
    const all = [...cut.devices]
    const devices = all.filter((device) => !asked || asked.has(device))
    if (devices.length > 0) {
      await addRemovals(store, devices)
      await noteTakenOut(store, devices, cut.confirmed)
      await keepCut(store, { ...cut, devices: new Set(all.filter((device) => !devices.includes(device))) })
    }
    return { read: await readAll(store), isAny: devices.length > 0 }
  })
  tell(read)
  return isAny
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
  for (const name of [removalsName, takenOutName, cutName]) await done(store('device').delete(name))
}

/** Without what cannot be read of it. */
async function readCut(store: Stores): Promise<Cut> {
  const { devices, confirmed } = (await done<Partial<Cut> | undefined>(store('device').get(cutName))) ?? {}
  return { devices: isOfNames(devices) ? devices : new Set(), confirmed: isOfNames(confirmed) ? confirmed : new Set() }
}

const readOf = async (store: Stores, name: string): Promise<ReadonlySet<Identifier>> => (await done<ReadonlySet<Identifier> | undefined>(store('device').get(name))) ?? new Set()
const readAll = async (store: Stores): Promise<Removals> => ({ leaving: await readOf(store, removalsName), takenOut: await readTakenOut(store) })
const readTakenOut = async (store: Stores): Promise<TakenOut> => (await done<TakenOut | undefined>(store('device').get(takenOutName))) ?? new Map()
const keepTakenOut = async (store: Stores, takenOut: TakenOut): Promise<void> => void (takenOut.size > 0 && (await done(store('device').put(takenOut, takenOutName))))

async function keepCut(store: Stores, cut: Cut): Promise<void> {
  if (cut.devices.size === 0) await done(store('device').delete(cutName))
  else await done(store('device').put(cut, cutName))
}

async function keep(store: Stores, name: string, devices: ReadonlySet<Identifier>): Promise<void> {
  if (devices.size === 0) await done(store('device').delete(name))
  else await done(store('device').put(devices, name))
}
