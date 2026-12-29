import { signal, type ReadonlySignal } from '@preact/signals'
import type { Identifier } from './crypto/identifier.ts'
import { done, inTransaction, type Stores } from './database.ts'
import { placeHere } from './device-store.ts'
import { guestsKept, isOfNames, without, withoutGuests, type Confirmed } from './devices/confirmed.ts'
import { noneRefused, noteAsked, refusedOf, type Refused } from './refused-store.ts'
import { choiceIn, forgetChoice, noteChosenIn, type PlacesChosen } from './sync/join-tries.ts'

const removalsName = 'removals'
const takenOutName = 'takenOutHere'
const cutName = 'cutOff'

/** Those that the storage was about to refuse, and those that the user said to keep, though `about` were out already. */
type Cut = { devices: ReadonlySet<Identifier>; confirmed: Confirmed; about: ReadonlySet<Identifier> }

/** Those that the user took out from here, each with the ones it had let in that the user keeps. Another one may come to be known of later. */
export type TakenOut = ReadonlyMap<Identifier, ReadonlySet<Identifier>>

/** `leaving` are to leave the vault and have their place still. Those that are `refused` by its storage may have theirs too, if the user kept them after all. */
export type Removals = { leaving: ReadonlySet<Identifier>; takenOut: TakenOut; refused: Refused }

const current = signal<Removals>({ leaving: new Set(), takenOut: new Map(), refused: noneRefused })
/** As they were last read or changed by this page: `pendingRemovals` has it know those of another tab, or of before. */
export const removals: ReadonlySignal<Removals> = current

const namesIn = ({ takenOut }: Removals): ReadonlySet<string> => new Set([...takenOut].flatMap(([device, kept]) => [device, ...[...kept].map((guest) => `${device} ${guest}`)]))

function tell(read: Removals): Removals {
  const areSame = (one: ReadonlySet<string>, other: ReadonlySet<string>) => one.size === other.size && [...one].every((device) => other.has(device))
  const { leaving, refused } = current.value
  const isSame = areSame(read.leaving, leaving) && areSame(namesIn(read), namesIn(current.value)) && areSame(read.refused.sure, refused.sure) && areSame(read.refused.maybe, refused.maybe)
  if (!isSame) current.value = read
  return read
}

/**
 * The devices that the user takes out of the vault, until they are out of it. They are kept for neither a storage that does not answer nor the end of the page to have
 * the user believe that a lost device is out when it is not. One that the user kept since, by a try to join that may have come to something, is not among them: see `settleChoice`.
 */
export const pendingRemovals = async (): Promise<ReadonlySet<Identifier>> => tell(await inTransaction('readonly', ['device'], readAll)).leaving

/**
 * Adds `devices` of `vault` to them, but for this browser, which does not take itself out, and gives those that it added. Fails, with nothing kept, when this browser is not of
 * that vault, or not any more. `isAsked` says that its storage is to be asked to refuse them at once.
 */
export async function noteRemovals(vault: Identifier, devices: Iterable<Identifier>, isAsked = false): Promise<Identifier[]> {
  const { read, noted } = await inTransaction('readwrite', ['device'], async (store) => {
    const here = await placeHere(store)
    if (here?.vault !== vault) throw new Error('this browser is of another vault')
    const noted = [...devices].filter((device) => device !== here.device)
    await addRemovals(store, noted)
    await noteTakenOut(store, noted)
    if (isAsked) await noteAsked(store, vault, noted)
    return { noted, read: await readAll(store) }
  })
  tell(read)
  return noted
}

/** Has the user be asked about those that `devices` had let in, once they are out, but for those that a yes was said of as guests: it holds for `devices`, and for those that it was `about` besides. */
export async function noteTakenOut(store: Stores, devices: Iterable<Identifier>, confirmed: Confirmed = new Set(), about: ReadonlySet<Identifier> = new Set()): Promise<void> {
  const names = new Set(devices)
  // Whoever takes one out again is asked again.
  const all = new Map([...(await readTakenOut(store)), ...[...names].map((device) => [device, new Set<Identifier>()] as const)])
  await keepTakenOut(store, new Map([...all].map(([device, kept]) => [device, names.has(device) || about.has(device) ? new Set([...kept, ...guestsKept(confirmed)]) : kept] as const)))
}

/**
 * Keeps that the storage of `vault` is about to refuse `devices`, before it hears of it: they have their place still, and lose it whatever stops this page. No exchange looks at them: they are to
 * leave by the hand of whoever asked, until `takeUpCut`. They take the place of `former`, that the same page noted before, and so does what was
 * said with them, unless others are noted too. Fails, with nothing kept, when this browser is not of that vault any more.
 */
export const noteCut = (vault: Identifier, { devices, confirmed, about }: Cut, former: ReadonlySet<Identifier> = new Set()): Promise<void> =>
  inTransaction('readwrite', ['device'], async (store) => {
    if ((await placeHere(store))?.vault !== vault) throw new Error('this browser is of another vault')
    const kept = await readCut(store)
    await nowLeaving(store, devices)
    const others = [...kept.devices].filter((device) => !former.has(device))
    const said = others.length > 0 ? { confirmed: new Set([...kept.confirmed, ...confirmed]), about: new Set([...kept.about, ...about]) } : { confirmed, about }
    await keepCut(store, { devices: new Set([...others, ...devices]), ...said })
  })

/** The storage refused none of `devices` after all, or they are out: `areOut`. */
export const settleCut = async ({ devices, confirmed, about }: Cut, areOut: boolean): Promise<void> =>
  void tell(
    await inTransaction('readwrite', ['device'], async (store) => {
      const former = await readCut(store)
      await keepCut(store, { ...former, devices: new Set([...former.devices].filter((device) => !devices.has(device))) })
      if (areOut) await noteTakenOut(store, devices, confirmed, about)
      return readAll(store)
    }),
  )

/** Has the next exchange take out those that nobody goes on with any more, of `asked` when it is given, but for those that the user kept since. False when there is none. */
export async function takeUpCut(asked?: ReadonlySet<Identifier>): Promise<boolean> {
  const { read, isAny } = await inTransaction('readwrite', ['device'], async (store) => {
    const cut = await readCut(store)
    const all = [...cut.devices]
    const kept = await keptSince(store)
    const devices = all.filter((device) => (!asked || asked.has(device)) && !kept.has(device))
    if (devices.length > 0) {
      await addRemovals(store, devices)
      await noteTakenOut(store, devices, cut.confirmed, cut.about)
      await keepCut(store, { ...cut, devices: new Set(all.filter((device) => !devices.includes(device))) })
    }
    return { read: await readAll(store), isAny: devices.length > 0 }
  })
  tell(read)
  return isAny
}

/** Adds `devices` to those that leave, in the transaction that keeps the place of this browser: whoever calls it knows the vault. */
export async function addRemovals(store: Stores, devices: Iterable<Identifier>): Promise<void> {
  const leaving = [...devices]
  await nowLeaving(store, leaving)
  await keep(store, removalsName, new Set([...(await readOf(store, removalsName)), ...leaving]))
}

/** Those that the user kept by the last try to join this very vault, which may have come to something though nothing tells so: they are not to leave, whatever was asked for before it. */
async function keptSince(store: Stores): Promise<ReadonlySet<Identifier>> {
  const [here, chosen] = [await placeHere(store), await choiceIn(store)]
  return new Set(chosen && here?.vault === chosen.vault ? [...chosen.shown].filter((device) => !chosen.leaving.has(device)) : [])
}

/** The user takes `devices` out: what was said of them by a try to join before that is no more. */
async function nowLeaving(store: Stores, devices: Iterable<Identifier>): Promise<void> {
  const chosen = await choiceIn(store)
  const names = new Set([...devices].filter((device) => chosen?.shown.has(device)))
  if (!chosen || names.size === 0) return
  const along = new Set([...(chosen.along ?? [])].filter((device) => !names.has(device)))
  const confirmed = without(chosen.confirmed ?? new Set(), names)
  const isAnyNew = [...names].some((device) => !chosen.leaving.has(device))
  await noteChosenIn(store, { ...chosen, leaving: new Set([...chosen.leaving, ...names]), confirmed: isAnyNew ? withoutGuests(confirmed) : confirmed, along })
}

/**
 * This browser has its place in `vault`, whose other `active` devices have theirs, as an exchange has just shown: no try to join it is to come to anything any more. The last word of the user holds:
 * those that the last one kept are not to leave any more, and those that the user took out by it are to. Nothing else that was said then answers for anything. True when there are such ones.
 */
export async function settleChoice(vault: Identifier, active: ReadonlySet<Identifier>): Promise<boolean> {
  if ((await inTransaction('readonly', ['device'], choiceIn))?.vault !== vault) return false
  const { read, isAny } = await inTransaction('readwrite', ['device'], async (store) => {
    const [chosen, here] = [await choiceIn(store), await placeHere(store)]
    if (chosen?.vault !== vault || here?.vault !== vault) return { read: await readAll(store), isAny: false }
    const [kept, cut, leaving] = [await keptSince(store), await readCut(store), await readOf(store, removalsName)]
    const less = (devices: ReadonlySet<Identifier>) => [...devices].filter((device) => !kept.has(device))
    const added = [...chosen.leaving].filter((device) => active.has(device) && device !== here.device && !chosen.along?.has(device) && !leaving.has(device))
    await keep(store, removalsName, new Set([...less(leaving), ...added]))
    await noteTakenOut(store, added, chosen.confirmed, chosen.leaving)
    await keepCut(store, { ...cut, devices: new Set(less(cut.devices)) })
    await forgetChoice(store)
    return { read: await readAll(store), isAny: added.length > 0 }
  })
  tell(read)
  return isAny
}

/** Those that the user wants out of the vault that this browser has, or lost its place in, whether they are out or not, and those that were taken out from here: for whoever joins it again. */
export const wantedOut = (): Promise<{ leaving: ReadonlySet<Identifier>; takenOut: TakenOut }> =>
  inTransaction('readonly', ['device'], wantedIn)

async function wantedIn(store: Stores): Promise<Pick<Removals, 'leaving' | 'takenOut'>> {
  const [kept, { leaving, takenOut }, { devices }] = [await keptSince(store), await readAll(store), await readCut(store)]
  return { leaving: new Set([...leaving, ...[...devices].filter((device) => !kept.has(device))]), takenOut }
}

/** Keeps what the user says of the devices by a try to join, before anyone hears of it. Those that another tab was told to take out since `seen` was read are to leave all the same. */
export const noteTry = (chosen: PlacesChosen, seen: ReadonlySet<Identifier>): Promise<void> =>
  inTransaction('readwrite', ['device'], async (store) => {
    const since = [...(await wantedIn(store)).leaving].filter((device) => !seen.has(device))
    await noteChosenIn(store, chosen)
    await nowLeaving(store, since)
  })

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

/**
 * To be called in the transaction that gives up the place that this browser had, for one under a keyring that says which devices are `active` and which are out. The user said by the try to join whom
 * it is to be without: what was asked for besides, by another tab meanwhile, holds, and so does what was said of those that came by one that is out.
 */
export async function carryRemovals(store: Stores, active: ReadonlySet<Identifier>): Promise<void> {
  const { leaving, takenOut } = await wantedIn(store)
  await keep(store, removalsName, new Set([...leaving].filter((device) => active.has(device))))
  await done(store('device').delete(cutName))
  await done(store('device').delete(takenOutName))
  await keepTakenOut(store, new Map([...takenOut].filter(([device]) => !active.has(device) || leaving.has(device))))
}

/** As `noteTakenOut` for `devices`, in the transaction that takes a place without them: what was said of those that came by one that was `outBefore` is not asked about again. */
export async function noteLeftOut(store: Stores, devices: Iterable<Identifier>, confirmed: Confirmed, outBefore: ReadonlySet<Identifier>): Promise<void> {
  const known = await readTakenOut(store)
  const all = new Set(devices)
  await noteTakenOut(store, [...all].filter((device) => !outBefore.has(device) || !known.has(device)), confirmed, all)
}

/** Without what cannot be read of it. */
async function readCut(store: Stores): Promise<Cut> {
  const { devices, confirmed, about } = (await done<Partial<Cut> | undefined>(store('device').get(cutName))) ?? {}
  return { devices: isOfNames(devices) ? devices : new Set(), confirmed: isOfNames(confirmed) ? confirmed : new Set(), about: isOfNames(about) ? about : new Set() }
}

const readOf = async (store: Stores, name: string): Promise<ReadonlySet<Identifier>> => (await done<ReadonlySet<Identifier> | undefined>(store('device').get(name))) ?? new Set()
async function readAll(store: Stores): Promise<Removals> {
  const [here, kept] = [await placeHere(store), await keptSince(store)]
  const leaving = new Set([...(await readOf(store, removalsName))].filter((device) => !kept.has(device)))
  return { leaving, takenOut: await readTakenOut(store), refused: here ? await refusedOf(store, here.vault) : noneRefused }
}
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
