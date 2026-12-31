import { sha256 } from './crypto/hash.ts'
import type { Bytes } from './crypto/bytes.ts'
import type { Identifier } from './crypto/identifier.ts'
import { areEqual, type Keyring } from './crypto/keyring.ts'
import { RefusedBytes } from './crypto/refused.ts'
import { signedEpoch } from './crypto/signed.ts'
import { openSnapshotHeader, openSnapshotState, type SnapshotHeader } from './crypto/snapshot.ts'
import { alone, done, inTransaction, type Stores } from './database.ts'
import { nameInClocks } from './clock.ts'
import { checkHeld } from './device-store.ts'
import { change, clockFrom, isAwaySince, isWholeUnknown, notePartial, noteLater, readAll, readHeld, readState, rememberedMillis, type PageReading } from './journal-store.ts'
import { heldBut, refusedAfter, takenIn } from './refused-records.ts'
import { emptyOverlay, readClock, SetAddition, type Overlay } from './shared/shared.mjs'
import { isTakenOver } from './place-store.ts'
import { latestClock } from './redating.ts'
import { keepState, sealState } from './shared-state.ts'
import { areHeld, holds, joined, type HeldCounters } from './sync/counters.ts'
import { isGivenUp } from './sync/later-key.ts'
import { readRecords, type ReceivedRecords } from './sync/records.ts'
import type { StoredSnapshot, VaultStorage } from './sync/vault-storage.ts'

/** The hash of the header that was left out last: its attachment is not asked for again by each exchange. `laterEpoch`: it waited in vain for that key, which may still come. */
let refused: { hash: Bytes; laterEpoch: number | null } | null = null

/** The hash of the header that waits for a later vault key: those before it are asked for once. */
let later: Bytes | null = null

type SnapshotStorage = Pick<VaultStorage, 'attachment' | 'snapshots'>

export type SnapshotReading = PageReading & {
  /** Whether nothing was read for longer than removals are remembered. */
  isAway: boolean
}

/** Whether the last reading was longer ago than removals are remembered. */
export const wasAway = (): Promise<boolean> =>
  inTransaction('readonly', ['device'], async (store) => isAwaySince((await readState(store)).readAt))

/**
 * Merges `latest`, the latest snapshot of the storage, with the state. Its attachment is asked for when it stands for something that was not read. `startedFrom` when the
 * journal goes on from where it was made, which is so when none of it was read yet, or when this device was away. `keyringBehind` when it is of an author or a
 * vault key that a later keyring may bring; when there is none, one of a later key waits for so long, and the journal is read without it. One that is refused is left out,
 * with a warning. Either leaves its place to the one before when this device starts from it. Fails as `receivePage` and the storage do.
 */
export async function receiveSnapshot(
  storage: SnapshotStorage,
  self: Identifier,
  held: Keyring,
  latest: StoredSnapshot,
  reading: SnapshotReading,
): Promise<'done' | 'startedFrom' | 'keyringBehind'> {
  const { isKeyringLast, isAway, warn } = reading
  const hash = sha256(latest.header)
  const state = await inTransaction('readonly', ['device'], readState)
  if (refused?.laterEpoch && refused.laterEpoch <= held.epoch) refused = null
  let laterEpoch: number | null = null
  try {
    if (refused && areEqual(refused.hash, hash)) {
      laterEpoch = refused.laterEpoch
      throw new RefusedBytes('content')
    }
    const epoch = signedEpoch(latest.header)
    if (epoch > held.epoch && isKeyringLast) {
      if (isGivenUp(state.laterKey, Date.now())) {
        laterEpoch = epoch
        throw new RefusedBytes('epoch')
      }
      await noteLater(held, epoch)
      // Nobody may ever have that key: what can be read is not to wait for it.
      const isNew = !later || !areEqual(later, hash)
      const taken = isNew && (state.position === null || isAway) ? await takeFormer(storage, self, held, hash, reading) : 'done'
      later = hash
      return taken
    }
    const taken = await takeSnapshot(storage, self, held, latest, reading)
    if (taken !== 'keyringBehind') refused = null
    return taken
  } catch (error) {
    if (!(error instanceof RefusedBytes)) throw error
    const isNew = !refused || !areEqual(refused.hash, hash)
    const taken = isNew && (state.position === null || isAway) ? await takeFormer(storage, self, held, hash, reading) : 'done'
    refused = { hash, laterEpoch }
    warn('refusedSnapshot')
    return taken
  }
}

/** Takes the latest that can be read of those before the one of hash `unreadable`, if any: the token of a device is enough to put one there that nobody reads. */
async function takeFormer(storage: SnapshotStorage, self: Identifier, held: Keyring, unreadable: Bytes, reading: SnapshotReading): Promise<'done' | 'startedFrom'> {
  const { all, isWhole } = await storage.snapshots()
  for (const former of all) {
    if (areEqual(sha256(former.header), unreadable)) continue
    try {
      const taken = await takeSnapshot(storage, self, held, former, { ...reading, isKeyringLast: true })
      if (taken !== 'keyringBehind') return taken
    } catch (error) {
      if (!(error instanceof RefusedBytes)) throw error
    }
  }
  if (isWhole === false) await notePartial(held, true)
  // The journal, read from its start, then says everything.
  else if (isWhole && (await isWholeUnknown())) await notePartial(held, false)
  return 'done'
}

/**
 * The storage has no snapshot, and this device is to read the journal from its start. One may have stood for that and be gone, with whoever put it there: the storage is asked, once, whether
 * anything was ever deleted. What is missing then is said until a snapshot comes.
 */
export async function receiveNone(storage: Pick<SnapshotStorage, 'snapshots'>, held: Keyring): Promise<void> {
  if (await isWholeUnknown()) await notePartial(held, (await storage.snapshots()).isWhole === false)
}

async function takeSnapshot(storage: SnapshotStorage, self: Identifier, held: Keyring, { header: sealed, covers }: StoredSnapshot, { isKeyringLast, isAway, warn }: SnapshotReading) {
  const { state, counters, isOver } = await inTransaction('readonly', ['device', 'seen'], async (store) => ({ state: await readState(store), counters: await readHeld(store), isOver: await isTakenOver(store, sha256(sealed)) }))
  const header = openHeader(sealed, held, isKeyringLast, isOver)
  const hash = sha256(sealed)
  if (!header) return 'keyringBehind'
  // As long as something of a former one was left out, any other may bring it.
  const isOther = state.refused.snapshots.length > 0 && !(state.snapshot && areEqual(state.snapshot.hash, hash))
  const isKnown = !isOther && areAllHeld(header.covered, withOwn(heldBut(counters, state.refused), self, state.lastCounter))
  const said = isKnown ? null : readRecords(await stateOf(storage, header, held))
  return keep({ self, held, header, hash, said, covers, isAway, warn })
}

/** Whether the latest snapshot, as last looked at, was left out by this page. */
export const isLatestRefused = (): boolean => refused !== null

/** Whether it was the one of the header `sealed`. */
export const isRefused = (sealed: Bytes): boolean => refused !== null && areEqual(refused.hash, sha256(sealed))

/** What the snapshot of the header `sealed` stands for, whoever made it, one that lost its place included; null when it does not open. */
export function coveredBy(sealed: Bytes, keyring: Keyring): HeldCounters | null {
  try {
    return openHeader(sealed, keyring, true, true)?.covered ?? null
  } catch (error) {
    if (error instanceof RefusedBytes) return null
    throw error
  }
}

/** Null when a later keyring may have what is missing to open it. */
function openHeader(sealed: Bytes, keyring: Keyring, isKeyringLast: boolean, isTakenOver: boolean): SnapshotHeader | null {
  const epoch = signedEpoch(sealed)
  if (epoch > keyring.epoch) return null
  const vaultKey = keyring.vaultKeyOf(epoch)
  if (!vaultKey) throw new RefusedBytes('epoch')
  let isKnown = true
  try {
    return openSnapshotHeader(sealed, keyring.vault, vaultKey, (author) => {
      const device = keyring.body.devices.find(({ identifier }) => identifier === author)
      isKnown = device !== undefined
      // Null for a revoked device too: whoever revoked it had read what that one published, and publishes in its place. This browser had not, when it joined by the words.
      return isTakenOver && device ? device.signingKey : keyring.signingKeyOf(author)
    })
  } catch (error) {
    if (!isKnown && !isKeyringLast) return null
    throw error
  } finally {
    vaultKey.close()
  }
}

async function stateOf(storage: Pick<VaultStorage, 'attachment'>, header: SnapshotHeader, keyring: Keyring): Promise<unknown[]> {
  const sealed = await storage.attachment(header.attachment.identifier)
  if (!sealed) throw new RefusedBytes('content')
  const vaultKey = keyring.vaultKeyOf(header.epoch)!
  try {
    return await openSnapshotState(sealed, header, keyring.vault, vaultKey)
  } finally {
    vaultKey.close()
  }
}

type Taken = {
  self: Identifier
  held: Keyring
  header: SnapshotHeader
  hash: Bytes
  /** The state it holds, null when it tells nothing new. */
  said: ReceivedRecords | null
  covers: string
} & Pick<SnapshotReading, 'isAway' | 'warn'>

/** Merges it, together with what it stands for and where the journal goes on from. What this device read and wrote is looked at again: the storage took its time. */
const keep = ({ self, held, header, hash, said, covers, isAway, warn }: Taken): Promise<'done' | 'startedFrom'> =>
  alone(async () => {
    const { state, kept, shared } = await readAll(held)
    const counters = await inTransaction('readonly', ['device', 'seen'], readHeld)
    const others = new Map([...counters].filter(([author]) => author !== self))
    const isWhole = areAllHeld(others, header.covered)
    // One that was away read some entries before the snapshot, which had to wait: they are read again after it, and what they added meanwhile is nobody's removal.
    const isAnew = isAway && said !== null
    const isStart = state.position === null || isAnew
    let [next, lastClock]: [Bytes | null, string | null] = [null, state.lastClock]
    let refused = said ? refusedAfter(state.refused, header.covered) : state.refused
    if (said) {
      const isOwnWhole = areAllHeld(withOwn(new Map(), self, state.lastCounter), header.covered)
      const now = Date.now()
      const absent = isWhole || isAnew ? absentFrom(said, shared, isOwnWhole ? null : self) : []
      const removals = isWhole ? absent.map(({ record, element, tag }) => new SetAddition(record, element, tag, now)) : []
      const received = { fields: said.fields, entries: [...said.entries, ...removals] }
      const before = isWhole ? shared : without(absent, shared)
      lastClock = clockFrom(state, received)
      const taken = takenIn(before, received)
      if (taken.left.length > 0) {
        warn('refusedEntry')
        // Those that are read again after it will say so again.
        const entries = isAnew ? state.refused.entries.filter(({ author, counter }) => header.covered.has(author) && holds(header.covered.get(author)!, counter)) : state.refused.entries
        refused = { ...state.refused, entries, snapshots: [...new Set([...state.refused.snapshots, header.author])] }
      } else if (isAnew) refused = { ...refused, entries: [] }
      next = await sealState(withoutOldRemovals(taken.state, now - rememberedMillis), kept.key)
      if (isAway) warn('awayTooLong')
    }
    await inTransaction('readwrite', ['device', 'seen'], async (store) => {
      await checkHeld(store, held)
      if (next) await keepState(store, next)
      if (isAnew) await forgetSeen(store, header.covered)
      const covered = new Map(isAnew ? [] : state.covered)
      for (const [author, seen] of header.covered) covered.set(author, joined(covered.get(author) ?? { max: 0, gaps: [] }, seen))
      await change(store, { covered, lastClock, isPartial: false, refused, snapshot: { hash, epoch: header.epoch }, settled: said ? latestClock(state.settled, [said]) : state.settled, ...(isStart && { position: covers, readAt: Date.now() }) })
    })
    return isStart ? 'startedFrom' : 'done'
  })

const nameOf = ({ record, element, tag }: SetAddition): string => JSON.stringify([record, element, tag])

/** What stands in `shared` and is not in `said`. An entry of `untold`, this device, may still be on its way there: what it added stays. */
function absentFrom({ entries }: ReceivedRecords, { additions }: Overlay, untold: Identifier | null): SetAddition[] {
  const there = new Set(entries.map(nameOf))
  const own = untold && nameInClocks(untold)
  return additions.filter((one) => (one.removedAt ?? null) === null && !there.has(nameOf(one)) && !(own && readClock(one.tag)?.device === own))
}

const without = (left: SetAddition[], { writes, additions }: Overlay): Overlay => {
  const names = new Set(left.map(nameOf))
  return emptyOverlay().mergedWith(writes, additions.filter((one) => !names.has(nameOf(one))))
}

/** Has the entries that `covered` does not count read again. */
async function forgetSeen(store: Stores, covered: HeldCounters): Promise<void> {
  for (const name of (await done(store('seen').getAllKeys())) as [Identifier, number][]) {
    const there = covered.get(name[0])
    if (!there || !holds(there, name[1])) await done(store('seen').delete(name))
  }
}

export const withoutOldRemovals = ({ writes, additions }: Overlay, before: number): Overlay => emptyOverlay().mergedWith(writes, additions.filter(({ removedAt }) => (removedAt ?? null) === null || removedAt! >= before))

/** With those that `self`, this device, wrote, sent or not. */
export const withOwn = (counters: HeldCounters, self: Identifier, last: number): HeldCounters => new Map([...counters, [self, { max: last, gaps: [] }]])

export const areAllHeld = (seen: HeldCounters, held: HeldCounters): boolean => [...seen].every(([author, each]) => areHeld(each, held.has(author) ? [held.get(author)!] : []))
