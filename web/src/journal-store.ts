import { clockAfter, checkSkew } from './clock.ts'
import { recordsOfEntries, recordsOfEntry, written, type Change } from './changes.ts'
import { randomBytes, type Bytes } from './crypto/bytes.ts'
import { sha256 } from './crypto/hash.ts'
import { identifierOf, type Identifier } from './crypto/identifier.ts'
import { entryBody, entryEpoch, entryIdentifier, openEntry, sealEntry, sealEntryAgain } from './crypto/journal-entry.ts'
import { areEqual, SealedKeyring, type Keyring } from './crypto/keyring.ts'
import { RefusedBytes } from './crypto/refused.ts'
import type { Signer } from './crypto/ed25519.ts'
import { alone, done, inTransaction, storeNames, type Stores } from './database.ts'
import { checkHeld, openOwnDevice, replaceKeyrings, type OwnDevice } from './device-store.ts'
import { entriesTakenIn, nothingRefused, type Refused } from './refused-records.ts'
import { recordRules, type Overlay } from './shared/shared.mjs'
import { latestClock, redate } from './redating.ts'
import { keepState, openState, readKeptState, sealState } from './shared-state.ts'
import { areHeld, countersOf, joined, type HeldCounters } from './sync/counters.ts'
import { tellLeft } from './leaving.ts'
import { forgetChoices } from './saved.ts'
import { namingFiles } from './naming-files.ts'
import { filesLeftOut, noteUnneeded } from './unneeded-files.ts'
import { openEntries, type JournalWarning, type ReadEntry } from './sync/entry-reader.ts'
import { isGivenUp, isThere, waitingFor, type LaterKey } from './sync/later-key.ts'
import type { Followed } from './sync/keyring-follower.ts'
import { laterNews, type LastNews } from './sync/last-news.ts'
import { readRecords, type ReceivedRecords } from './sync/records.ts'
import type { JournalPage } from './sync/vault-storage.ts'

const journalName = 'journal'

/** Where this device stands. */
export type JournalState = {
  /** Where to go on reading from, null to read from the start. */
  position: string | null
  /** What of the journal waits for a later vault key, null when nothing does. */
  laterKey: LaterKey | null
  /** The number of the last entry of this device. */
  lastCounter: number
  /** The last clock value given here: the next one is after it, whatever the time says. */
  lastClock: string | null
  /** The latest clock value of what the storage gave or was sent: `redate` says what for. */
  settled: string | null
  /** How far ahead the clock of the storage was at the last contact. */
  skewMillis: number | null
  /** What the snapshots that were merged stood for. */
  covered: HeldCounters
  /** When the journal was last read. */
  readAt: number | null
  /** When each device last wrote, by the entries that were read. */
  lastNews: LastNews
  /** Whether the start of the journal was gone, and no snapshot gave what it said since. Null until the storage was asked. */
  isPartial: boolean | null
  /** The latest snapshot that was merged here or published from here, by the hash of its header; null before any. */
  snapshot: { hash: Bytes; epoch: number } | null
  /** What was left out of it all. */
  refused: Refused
}
const start: JournalState = {
  position: null,
  laterKey: null,
  lastCounter: 0,
  lastClock: null,
  settled: null,
  skewMillis: null,
  covered: new Map(),
  readAt: null,
  lastNews: new Map(),
  isPartial: null,
  snapshot: null,
  refused: nothingRefused(),
}

/**
 * An entry of this device, as sealed last. `hash` is that of the bytes it signed, whatever they are sealed under. `files` are the attachments that it names, as long as it waits:
 * once the storage has the entry it keeps them too, until a device deletes it, and naming one that is gone would have the entry refused for ever.
 */
export type OwnRow = { counter: number; sealed: Bytes; hash: Bytes; files?: Identifier[] }

/** An attachment as the storage is to have it. */
export type NamedFile = { identifier: Identifier; sealed: Bytes }

/** Whether something that the others wrote did not come here. */
export const isMissingIn = ({ laterKey, isPartial }: Pick<JournalState, 'laterKey' | 'isPartial'>): boolean => laterKey !== null || isPartial === true

/**
 * Keeps `changes`, made now, in the state and in entries that wait until the storage has them, all together. Their numbers are on the disk with them: no other
 * entry ever takes these. Fails with `WrongClock` under a clock that is wrong, and when this device is of no vault, or no more of the one
 * that `changes` are for: nothing is kept then. `file`, which one of them names, is kept with them until the storage has them: it may have to be sent again.
 */
export const writeChanges = async (changes: Change[], vault?: Identifier, file?: NamedFile): Promise<void> => void (await writeGesture(() => changes, vault, file))

/**
 * As `writeChanges`, for changes that depend on what is there: `make` says them of the state that they are added to, whatever another device wrote since a screen was
 * drawn, or null when there is no making them any more; `held` is the keyring that they are written under, and `isInPart` whether what the others wrote is not all here. The vault they are of is given back with the state that has them, or that null, nothing being kept then.
 */
export const writeGesture = (make: (state: Overlay, held: Pick<Keyring, 'vault' | 'body'>, isInPart: boolean) => Change[] | null, vault?: Identifier, file?: NamedFile): Promise<{ vault: Identifier; state: Overlay } | null> =>
  alone(async () => {
    const own = await openOwnDevice()
    if (!own) throw new Error('no keyring is kept')
    const { identifier, keyring } = own
    try {
      requireVault(keyring, vault)
      const { state, kept, shared } = await readAll(keyring)
      const changes = make(shared, keyring, state.readAt === null || isMissingIn(state))
      if (!changes) return null
      checkSkew(state.skewMillis)
      let { lastClock } = state
      const said = written(changes, () => (lastClock = clockAfter([lastClock], identifier)), shared)
      const entries = recordsOfEntries(said)
      const sealed = await Promise.all(entries.map((records, index) => sealRow(state.lastCounter + 1 + index, records, own, keyring)))
      const rows = namingFiles(sealed, entries, file ? [file.identifier] : [])
      if (rows.length === 0) return { vault: keyring.vault, state: shared }
      const now = shared.mergedWith(said.fields, said.entries)
      const next = await sealState(now, kept.key)
      const unneeded = changes.some(({ record }) => record === 'deleted_sources') ? filesLeftOut(shared, now) : []
      if (file && !rows.some(({ files }) => files)) throw new RangeError('no change names the file')
      await inTransaction('readwrite', ['device', 'waiting', 'files'], async (store) => {
        await checkHeld(store, keyring)
        if (file) await done(store('files').put(file.sealed, file.identifier))
        for (const row of rows) await done(store('waiting').add(row))
        await keepState(store, next)
        await noteUnneeded(store, keyring.vault, unneeded)
        await change(store, { lastCounter: rows.at(-1)!.counter, lastClock })
      })
      return { vault: keyring.vault, state: now }
    } finally {
      keyring.close()
    }
  })

/** Fails as `writeChanges` would now for `vault`, before what is long to do. */
export async function checkWriting(vault: Identifier): Promise<void> {
  const own = await openOwnDevice()
  if (!own) throw new Error('no keyring is kept')
  own.keyring.close()
  requireVault(own.keyring, vault)
  const { skewMillis, lastClock } = await inTransaction('readonly', ['device'], readState)
  checkSkew(skewMillis)
  clockAfter([lastClock], own.identifier)
}

function requireVault({ vault }: Keyring, asked: Identifier = vault): void {
  if (vault !== asked) throw new Error('this browser is of another vault')
}

export async function sealRow(counter: number, records: object[], { identifier, signer }: Pick<OwnDevice, 'identifier' | 'signer'>, keyring: Keyring): Promise<OwnRow> {
  const body = entryBody(identifier, counter, records)
  const place = { vault: keyring.vault, identifier: identifierOf(randomBytes(16)), epoch: keyring.epoch }
  return { counter, sealed: await sealEntry(body, place, keyring.vaultKey, signer), hash: sha256(body) }
}

/** Everything the household did, as this browser knows it: what was read, and what was changed here, sent or not. */
export async function sharedState(): Promise<Overlay> {
  const kept = await inTransaction('readonly', ['device'], readKeptState)
  if (!kept) throw new Error('no keyring is kept')
  return openState(kept)
}

/** What another transaction may not change meanwhile: to be called by whoever is `alone`. */
export async function readAll(held: Keyring) {
  const read = await inTransaction('readonly', ['device', 'waiting'], async (store) => {
    await checkHeld(store, held)
    return { state: await readState(store), kept: (await readKeptState(store))!, waiting: await readWaiting(store) }
  })
  return { ...read, shared: await openState(read.kept) }
}

export const journalPosition = (): Promise<string | null> => inTransaction('readonly', ['device'], async (store) => (await readState(store)).position)

/** Has the journal read again from what waited for a later vault key, when `held` has it. When the journal was last read stays as it is. */
export const takeUpLater = (held: Keyring): Promise<void> =>
  inTransaction('readwrite', ['device'], async (store) => {
    await checkHeld(store, held)
    const { laterKey } = await readState(store)
    if (isThere(laterKey, held.epoch)) await change(store, { position: laterKey.position, laterKey: null })
  })

/** Has all that this version may keep of what another one left out be read again, once: the journal from its start, and the snapshot when it was one. */
export const takeUpRefused = (held: Keyring): Promise<void> =>
  inTransaction('readwrite', ['device', 'seen'], async (store) => {
    await checkHeld(store, held)
    const { refused } = await readState(store)
    if (refused.rules === recordRules.get()) return
    const isAny = refused.entries.length + refused.snapshots.length > 0
    for (const { author, counter } of refused.entries) await done(store('seen').delete([author, counter]))
    await change(store, { refused: nothingRefused(), ...(isAny && { position: null, laterKey: null }), ...(refused.snapshots.length > 0 && { covered: new Map(), isPartial: null }) })
  })

/** Something of `epoch`, later than that of `held`, comes after how far the journal is read. */
export const noteLater = (held: Keyring, epoch: number): Promise<void> =>
  inTransaction('readwrite', ['device'], async (store) => {
    await checkHeld(store, held)
    const { laterKey, position } = await readState(store)
    await change(store, { laterKey: waitingFor(laterKey, epoch, position, Date.now()) })
  })

/** Has the journal read from its start: the storage does not know the position any more. */
export const forgetPosition = (held: Keyring): Promise<void> =>
  inTransaction('readwrite', ['device'], async (store) => {
    await checkHeld(store, held)
    await change(store, { position: null, laterKey: null })
  })

/** Whether nothing says yet if this device has all that the vault holds: neither a snapshot, nor the storage. */
export const isWholeUnknown = (): Promise<boolean> => inTransaction('readonly', ['device'], async (store) => (await readState(store)).isPartial === null)

export const notePartial = (held: Keyring, isPartial: boolean): Promise<void> =>
  inTransaction('readwrite', ['device'], async (store) => {
    await checkHeld(store, held)
    await change(store, { isPartial })
  })

/** Keeps how far ahead the clock of the storage is, for `writeChanges` to know offline too. Nothing is kept once the vault is left. */
export const keepSkew = (skewMillis: number): Promise<void> =>
  inTransaction('readwrite', ['device'], async (store) => {
    if (await readKeptState(store)) await change(store, { skewMillis })
  })

/** How long a removal is remembered. What a snapshot does not hold any more, though it stands for every entry that said so, was therefore removed. */
export const rememberedMillis = 180 * 24 * 3_600_000

/** Whether the last reading was longer ago than removals are remembered. */
export const isAwaySince = (readAt: number | null): boolean => readAt !== null && readAt < Date.now() - rememberedMillis

/** When the journal was read last, once it is read now. A device that was away stays so while something waits for its key: it may be the snapshot that it is to start from. */
const readNow = (readAt: number | null, laterKey: LaterKey | null): number | null => (laterKey !== null && isAwaySince(readAt) ? readAt : Date.now())

export type PageReading = { isKeyringLast: boolean; warn(warning: JournalWarning): void }

/**
 * Reads `page`, asked for from the position `from`, and merges it with the state. That is kept together with where the page ends and what was read: whatever
 * stops this browser, a page is applied or is read again, and reading one again changes nothing. An entry of this device that comes back waits no more. `moved`,
 * with nothing kept, when another tab went on from `from` meanwhile; `keyringBehind` when a later keyring is needed, as `openEntries` says.
 */
export const receivePage = (own: Pick<OwnDevice, 'identifier' | 'signer'>, held: Keyring, from: string | null, page: Pick<JournalPage, 'entries' | 'cursor'>, reading: PageReading) =>
  alone(async (): Promise<'kept' | 'moved' | 'keyringBehind'> => {
    const { state, kept, shared, waiting } = await readAll(held)
    if (state.position !== from) return 'moved'
    const opened = openEntries(page.entries, { ...reading, keyring: held, covered: state.covered })
    if (!opened) return 'keyringBehind'
    const laterKey = opened.laterEpoch === null ? state.laterKey : waitingFor(state.laterKey, opened.laterEpoch, from, Date.now())
    const { fresh, again } = await sortOut(opened.read, reading.warn)
    const { fields, entries } = readRecords(fresh.flatMap(({ records }) => records))
    const lastClock = clockFrom(state, { fields, entries })
    const taken = entriesTakenIn(shared, fresh)
    if (taken.refused.length > 0) reading.warn('refusedEntry')
    const next = fields.length + entries.length === 0 ? null : await sealState(taken.state, kept.key)
    const renamed = await Promise.all(takenNames(waiting, page.entries).map(async (row): Promise<OwnRow> => ({ ...row, sealed: await sealEntryAgain(row.sealed, held, own.signer) })))
    const back = [...fresh, ...again].filter(({ author }) => author === own.identifier)
    await inTransaction('readwrite', ['device', 'sent', 'waiting', 'seen', 'files'], async (store) => {
      await checkHeld(store, held)
      for (const { author, counter, hash } of fresh) await done(store('seen').add(hash, [author, counter]))
      for (const row of renamed) await done(store('waiting').put(row))
      for (const entry of back) await keepBack(store, entry)
      if (next) await keepState(store, next)
      await change(store, {
        position: page.cursor,
        laterKey,
        lastClock,
        settled: latestClock(state.settled, [{ fields, entries }]),
        readAt: readNow(state.readAt, laterKey),
        lastNews: laterNews(state.lastNews, fresh),
        refused: { ...state.refused, entries: [...state.refused.entries, ...taken.refused.map(({ author, counter }) => ({ author, counter }))] },
      })
    })
    return 'kept'
  })

/**
 * The last clock value once `received` is merged. It goes on from all that is said, as every merge does: the next change made here would otherwise lose to it
 * in silence. The time of this device has no part in it: a clock that is wrong keeps nobody from reading.
 */
export const clockFrom = ({ lastClock }: JournalState, received: ReceivedRecords): string | null => latestClock(lastClock, [received])

/** One number counts once: `again` are those read before, or twice in `read`, under whatever name. Another entry of the same number is left out. */
async function sortOut(read: ReadEntry[], warn: PageReading['warn']): Promise<{ fresh: ReadEntry[]; again: ReadEntry[] }> {
  const known = await inTransaction('readonly', ['seen'], async (store) => {
    const hashes = new Map<string, Bytes>()
    for (const { author, counter } of read) {
      const hash = await done<Bytes | undefined>(store('seen').get([author, counter]))
      if (hash) hashes.set(`${author}:${counter}`, hash)
    }
    return hashes
  })
  const [fresh, again]: ReadEntry[][] = [[], []]
  for (const entry of read) {
    const number = `${entry.author}:${entry.counter}`
    const former = known.get(number)
    if (former && !areEqual(former, entry.hash)) warn('twoEntriesOfOneNumber')
    else (former ? again : fresh)!.push(entry)
    if (!former) known.set(number, entry.hash)
  }
  return { fresh: fresh!, again: again! }
}

/** Those of `waiting` whose name the storage has for other bytes, which whoever writes to it put there. It would refuse them under that name for ever. */
function takenNames(waiting: OwnRow[], entries: Bytes[]): OwnRow[] {
  const there = new Map(entries.filter(isEntry).map((sealed) => [entryIdentifier(sealed), sealed]))
  return waiting.filter(({ sealed }) => {
    const other = there.get(entryIdentifier(sealed))
    return other && !areEqual(other, sealed)
  })
}

/** The storage has `entry`, of this device: it waits no more, unless what waits under its number is another one. */
async function keepBack(store: Stores, { counter, sealed, hash }: ReadEntry): Promise<void> {
  const waiting = await done<OwnRow | undefined>(store('waiting').get(counter))
  if (waiting && !areEqual(waiting.hash, hash)) return
  await keepAsSent(store, { counter, sealed, hash }, waiting?.files)
}

/** The storage has `row`, and with it `files`, which are kept here no more. */
async function keepAsSent(store: Stores, { counter, sealed, hash }: OwnRow, files: Identifier[] = []): Promise<void> {
  await done(store('waiting').delete(counter))
  await done(store('sent').put({ counter, sealed, hash } satisfies OwnRow))
  for (const file of files) await done(store('files').delete(file))
}

/** Notes that the journal is read to its end, and gives what is known to be missing from it. */
export async function noteEnd(keyring: Keyring): Promise<JournalWarning[]> {
  const { held, isWaiting, isPartial } = await inTransaction('readwrite', ['device', 'seen'], async (store) => {
    await checkHeld(store, keyring)
    const { readAt, laterKey, isPartial } = await readState(store)
    await change(store, { readAt: readNow(readAt, laterKey) })
    return { held: await readHeld(store), isWaiting: laterKey !== null && !isGivenUp(laterKey, Date.now()), isPartial }
  })
  const isMissing = keyring.body.devices.some(({ identifier, seen }) => {
    const read = held.get(identifier)
    return seen ? !areHeld(seen, read ? [read] : []) : (read?.gaps.length ?? 0) > 0
  })
  return [...(isMissing || isPartial ? (['missingEntry'] as const) : []), ...(isWaiting ? (['laterKey'] as const) : [])]
}

/** The entries whose content this device has: those it read, its own that came back included, and those that a snapshot stood for. */
export async function readHeld(store: Stores): Promise<HeldCounters> {
  const held = new Map(await readSeen(store))
  for (const [author, covered] of (await readState(store)).covered) held.set(author, joined(held.get(author) ?? { max: 0, gaps: [] }, covered))
  return held
}

async function readSeen(store: Stores): Promise<HeldCounters> {
  const counters = new Map<Identifier, number[]>()
  for (const [author, counter] of (await done(store('seen').getAllKeys())) as [Identifier, number][]) {
    const all = counters.get(author)
    if (all) all.push(counter)
    else counters.set(author, [counter])
  }
  return new Map([...counters].map(([author, all]) => [author, countersOf(all)]))
}

/**
 * Those to send next, `most` at most, the oldest first. The journal is read before: what the storage has already does not wait any more. What was written under a clock that was
 * ahead is dated again first, in the state too. Fails with `WrongClock`, nothing being changed, when the clocks are still too far apart.
 */
export const nextToSend = (own: Pick<OwnDevice, 'identifier' | 'signer'>, held: Keyring, skewMillis: number | null, most: number): Promise<Bytes[]> =>
  alone(async () => {
    const { state, kept, shared, waiting } = await readAll(held)
    if (waiting.length === 0) return []
    checkSkew(skewMillis)
    const { entries, settled, inState } = redate(waiting.map(({ sealed }) => readRecords(recordsOf(sealed, held))), state.settled, skewMillis, own.identifier)
    const rows = await Promise.all(waiting.map(async (row, index) => (entries[index] ? { ...row, ...(await sealRow(row.counter, recordsOfEntry(entries[index]), own, held)) } : row)))
    const isChanged = entries.some((entry) => entry !== null)
    const next = isChanged ? await sealState(inState(shared), kept.key) : null
    if (next || settled !== state.settled) {
      await inTransaction('readwrite', ['device', 'waiting'], async (store) => {
        await checkHeld(store, held)
        for (const [index, row] of rows.entries()) if (entries[index]) await done(store('waiting').put(row))
        if (next) await keepState(store, next)
        await change(store, { settled, ...(isChanged && { lastClock: settled }) })
      })
    }
    return rows.slice(0, most).map(({ sealed }) => sealed)
  })

/** Those of `entries` that wait still. */
export const stillWaiting = (entries: Bytes[]): Promise<Bytes[]> =>
  inTransaction('readonly', ['waiting'], async (store) => {
    const waiting = new Set((await readWaiting(store)).map(({ sealed }) => entryIdentifier(sealed)))
    return entries.filter((entry) => waiting.has(entryIdentifier(entry)))
  })

/** The attachments that `entries` name. Fails when one of these does not wait any more, or not as it was: nobody can tell then what it names. */
export const filesOf = (entries: Bytes[]): Promise<Identifier[]> =>
  inTransaction('readonly', ['waiting'], async (store) => {
    const waiting = byName(await readWaiting(store))
    return entries.flatMap((entry) => {
      const row = waiting.get(entryIdentifier(entry))
      if (!row) throw new WaitingMoved()
      return row.files ?? []
    })
  })

/** The sealed bytes of an attachment that an entry names, null when none that waits does. */
export const keptFile = async (identifier: Identifier): Promise<Bytes | null> =>
  (await inTransaction('readonly', ['files'], (store) => done<Bytes | undefined>(store('files').get(identifier)))) ?? null

/** Keeps `next`, the same entries sealed again, in the place of `former`. Fails, with nothing written, when one of them does not wait any more. */
export const replaceWaiting = (former: Bytes[], next: Bytes[]): Promise<void> =>
  alone(() =>
    inTransaction('readwrite', ['waiting'], async (store) => {
      const waiting = byName(await readWaiting(store))
      for (const [index, entry] of former.entries()) {
        const row = waiting.get(entryIdentifier(entry))
        if (!row) throw new WaitingMoved()
        await done(store('waiting').put({ ...row, sealed: next[index]! }))
      }
    }),
  )

/** The storage has `entries`: they wait no more. Those that another tab sealed again meanwhile are others, and wait still. */
export const keepSent = (entries: Bytes[]): Promise<void> =>
  alone(() =>
    inTransaction('readwrite', ['sent', 'waiting', 'files'], async (store) => {
      const waiting = byName(await readWaiting(store))
      for (const sealed of entries) {
        const row = waiting.get(entryIdentifier(sealed))
        if (row) await keepAsSent(store, row, row.files)
      }
    }),
  )

/**
 * Takes the branch that won, as `followKeyring` gave it, in the place of what came after the last keyring in common, up to `held`. All in one transaction:
 * what this device wrote under the keys given up waits again, sealed under the new one, whether the storage had it or not. The others do the same of what
 * they wrote; what was read of it is in the state, which stays. The journal is to be read from its start: what was written on the branch that won may stand
 * before the position.
 */
export const takeBranch = (held: Keyring, { keyring, taken, common }: Followed, signer: Signer): Promise<void> =>
  alone(async () => {
    const { epoch, own } = await inTransaction('readonly', ['device', 'sent', 'waiting'], async (store) => {
      const { versions } = await checkHeld(store, held)
      const shared = versions.find(({ version }) => version === common)
      if (!shared) throw new RangeError('the keyring in common is one of those kept')
      return { epoch: new SealedKeyring(shared.bytes).epoch, own: [...(await done<OwnRow[]>(store('sent').getAll())), ...(await readWaiting(store))] }
    })
    const lost = own.filter(({ sealed }) => entryEpoch(sealed) > epoch)
    const again = await Promise.all(lost.map(async (row): Promise<OwnRow> => ({ ...row, sealed: await sealEntryAgain(row.sealed, keyring, signer, held) })))
    await inTransaction('readwrite', ['device', 'sent', 'waiting'], async (store) => {
      await replaceKeyrings(store, held, common, taken)
      for (const row of again) {
        await done(store('sent').delete(row.counter))
        await done(store('waiting').put(row))
      }
      const { snapshot } = await readState(store)
      // One of a key that is given up opens for nobody any more.
      await change(store, { position: null, laterKey: null, ...(snapshot && snapshot.epoch > epoch && { snapshot: null }) })
    })
  })

/** What this device wrote and that nobody else has, as far as it knows: an answer that was lost may have left some of it at the storage. */
export type Unsent = {
  /** The number of each entry, for `leaveVault` to know that this was seen. */
  counters: number[]
  /** What these entries say, for the user to be told; null when they cannot be read. */
  records: unknown[] | null
}

/**
 * What is lost if this device leaves its vault now. It is read with the keyring kept, even when that one is not in force any more. A browser whose vault does
 * not open any more can leave it too: it then knows how much is lost, not what.
 */
export async function unsentChanges(): Promise<Unsent> {
  const { counters, sealed } = await inTransaction('readonly', ['waiting'], async (store) => {
    const waiting = await readWaiting(store)
    return { counters: waiting.map(({ counter }) => counter), sealed: waiting.map((row) => row.sealed) }
  })
  let keyring: Keyring | undefined
  try {
    keyring = (await openOwnDevice())?.keyring
    return { counters, records: sealed.flatMap((entry) => recordsOf(entry, keyring!)) }
  } catch {
    return { counters, records: null }
  } finally {
    keyring?.close()
  }
}

export function recordsOf(sealed: Bytes, keyring: Keyring): unknown[] {
  const vaultKey = keyring.vaultKeyOf(entryEpoch(sealed))
  if (!vaultKey) throw new RefusedBytes('epoch')
  try {
    return openEntry(sealed, keyring.vault, vaultKey, (name) => keyring.signingKeyOf(name)).records
  } finally {
    vaultKey.close()
  }
}

/** Something was written that `agreed` does not say. Nothing was erased. */
export class MoreUnsent extends Error {
  override readonly name = 'MoreUnsent'

  constructor() {
    super('more changes would be lost than was agreed to')
  }
}

/**
 * Erases all that this browser keeps of its vault, its own keys and the state included, in one transaction: all of it or nothing, whatever becomes of the page. It opens
 * nothing of the vault any more, and comes back as a new device. `agreed` is what the user was told is lost: more than that, and nothing is erased; less is
 * no matter, it was sent meanwhile. A tab that works on the vault fails at its next writing, and what any of them shows of it goes. What was chosen here for its
 * profiles is forgotten next.
 *
 * Never to be done because `followKeyring` says `leftOut` alone: whoever stole a device says so too, and the 24 words then give this one its place back.
 */
export async function leaveVault(agreed: Pick<Unsent, 'counters'>): Promise<void> {
  await inTransaction('readwrite', [...storeNames], async (store) => {
    if ((await readWaiting(store)).some(({ counter }) => !agreed.counters.includes(counter))) throw new MoreUnsent()
    for (const name of storeNames) await done(store(name).clear())
  })
  forgetChoices(['profile', 'ranking.', 'pin'])
  tellLeft()
}

export const readState = async (store: Stores): Promise<JournalState> => ({ ...start, ...(await done<Partial<JournalState> | undefined>(store('device').get(journalName))) })
export const change = async (store: Stores, changed: Partial<JournalState>): Promise<void> => void (await done(store('device').put({ ...(await readState(store)), ...changed }, journalName)))
export const readWaiting = (store: Stores): Promise<OwnRow[]> => done(store('waiting').getAll())
const byName = (rows: OwnRow[]) => new Map(rows.map((row) => [entryIdentifier(row.sealed), row]))

/** Another tab sent, or sealed again, what this one was about to. Nothing was written. */
export class WaitingMoved extends Error {
  override readonly name = 'WaitingMoved'

  constructor() {
    super('an entry does not wait any more')
  }
}

function isEntry(sealed: Uint8Array): boolean {
  try {
    entryEpoch(sealed)
    return true
  } catch (error) {
    if (error instanceof RefusedBytes) return false
    throw error
  }
}
