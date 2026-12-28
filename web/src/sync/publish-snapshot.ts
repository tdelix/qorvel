import { recordsOfEntry } from '../changes.ts'
import { sha256 } from '../crypto/hash.ts'
import { hex, type Bytes } from '../crypto/bytes.ts'
import { recoveryIdentifier } from '../crypto/identifier.ts'
import { areEqual, type Keyring } from '../crypto/keyring.ts'
import { sealSnapshot } from '../crypto/snapshot.ts'
import { alone, inTransaction } from '../database.ts'
import { checkHeld, KeyringMoved, type OwnDevice } from '../device-store.ts'
import { change, readAll, readHeld, rememberedMillis } from '../journal-store.ts'
import { heldBut, isHeldBack } from '../refused-records.ts'
import { areAllHeld, coveredBy, isLatestRefused, isRefused, withoutOldRemovals, withOwn } from '../snapshot-store.ts'
import type { Overlay } from '../shared/shared.mjs'
import type { HeldCounters } from './counters.ts'
import { isGivenUp } from './later-key.ts'
import { mayPass } from './ask-until.ts'
import { StorageRefusal, StorageUnreachable } from './storage.ts'
import type { StoredSnapshot, VaultStorage } from './vault-storage.ts'

/** The epoch of the first vault key. A new vault has nothing to start from but its journal, which that key opens. */
const firstEpoch = 1

type PublishingStorage = Pick<VaultStorage, 'keyring' | 'readSince' | 'publishSnapshot' | 'skewMillis'>

const firstWaitMillis = 2_000
const longestWaitMillis = 120_000

/**
 * The keyring, by its hash, under which each storage took no snapshot, and when to try again: what takes long to make is not made and sent again by each exchange. What the storage refuses
 * for good is, once the page is loaded again.
 */
const failed = new WeakMap<PublishingStorage, { inForce: string; until: number; wait: number }>()

/**
 * Publishes a snapshot under the vault key of `held` when that key is new: whoever changed it does, for the devices that come to start from what they can open, and for the storage
 * to delete what the former key opens. To be done once all is read and sent. Nothing is published that may lack something: the storage would delete it 30 days later. It is due as
 * long as no snapshot of that key was merged or published here, wherever this browser is stopped.
 *
 * It is due as well, under any key, when nobody reads the latest one and nothing is missing here: whoever joins would otherwise start from less.
 *
 * `published` when one of this browser stands from now on in the place of the latest one, `done` when there is nothing to do. `moved` when another keyring is in force. All is exchanged already: any other failure is none of the exchange. One that may pass says when to try again, each time later, up to 2 minutes.
 */
export async function publishSnapshot(storage: PublishingStorage, own: OwnDevice, held: Keyring): Promise<'done' | 'published' | 'moved' | { retryIn: number }> {
  const inForce = hex(held.hash)
  const kept = failed.get(storage)
  const former = kept?.inForce === inForce ? kept : undefined
  if (former && former.until > Date.now()) return former.until === Infinity ? 'done' : { retryIn: former.until - Date.now() }
  try {
    // Another tab that does it is enough.
    const end = await navigator.locks.request('qorvel-snapshot', { ifAvailable: true }, async (lock) => (lock ? await publishIfDue(storage, own, held) : 'done'))
    failed.delete(storage)
    return end
  } catch (error) {
    if (error instanceof KeyringMoved) return 'moved'
    if (!mayPass(error)) {
      failed.set(storage, { inForce, until: Infinity, wait: 0 })
      return 'done'
    }
    const wait = former ? Math.min(former.wait * 2, longestWaitMillis) : firstWaitMillis
    const retryIn = Math.max(wait, error instanceof StorageRefusal ? error.retryAfterSeconds * 1000 : 0)
    // The next exchange goes nowhere either when the network is gone: it is not held back when it comes back.
    failed.set(storage, { inForce, until: error instanceof StorageUnreachable ? 0 : Date.now() + retryIn, wait })
    return { retryIn }
  }
}

async function publishIfDue(storage: PublishingStorage, own: OwnDevice, held: Keyring): Promise<'done' | 'published' | 'moved'> {
  const here = await whatIsHere(own, held)
  if (!here) return 'done'
  const { position, covered } = here
  const latest = async () => (await storage.readSince(held, position, { limit: 1, isKeyringLast: true }))?.snapshot
  const there = await latest()
  // One of a key that nobody has yet is known to nobody here, and stays as long as it may come.
  if (there === undefined || !isToReplace(there, here, own, held)) return 'done'
  const earliest = Date.now() + Math.min(0, storage.skewMillis ?? 0)
  const { writes, additions } = withoutOldRemovals(here.shared, earliest - rememberedMillis)
  const sealed = await sealSnapshot(held, own.identifier, own.signer, covered, recordsOfEntry({ fields: writes, entries: additions }))
  // Another device may have published one meanwhile.
  const now = await latest()
  if (now === undefined || !isSame(now, there)) return 'done'
  if (!areEqual(await storage.keyring(), held.bytes)) return 'moved'
  if (!(await storage.publishSnapshot(sealed, position))) return 'done'
  await inTransaction('readwrite', ['device'], async (store) => {
    await checkHeld(store, held)
    await change(store, { snapshot: { hash: sha256(sealed.header), epoch: held.epoch } })
  })
  return 'published'
}

/** Whether the snapshot that is `there` is to leave its place: it is known here, or nobody can read it and nothing that it stood for is missing here. */
function isToReplace(there: StoredSnapshot | null, { isOfNewKey, read, former }: Here, { identifier }: OwnDevice, held: Keyring): boolean {
  if (!there) return isOfNewKey
  if (isRefused(there.header)) {
    const stoodFor = coveredBy(there.header, held)
    return !stoodFor || areAllHeld(stoodFor, read)
  }
  // One that was not merged here is another device's, which came first.
  return isOfNewKey && former !== null && areEqual(former, sha256(there.header)) && (held.body.signer === identifier || held.body.signer === recoveryIdentifier)
}

const isSame = (one: StoredSnapshot | null, other: StoredSnapshot | null): boolean => (one && other ? areEqual(one.header, other.header) : one === other)

/**
 * The state, with what it stands for and how far the journal is read, all of one moment, then the hash of the snapshot that was merged last. `read` has what was left out as well.
 * `isOfNewKey` when none of this key was merged or published here.
 */
type Here = { shared: Overlay; covered: HeldCounters; read: HeldCounters; position: string; former: Bytes | null; isOfNewKey: boolean }

/** Null when no snapshot is due, when something may be missing here, or when nobody could keep all of it. */
const whatIsHere = ({ identifier: self }: OwnDevice, held: Keyring): Promise<Here | null> =>
  alone(async () => {
    const { state, shared, waiting } = await readAll(held)
    const { position, laterKey, isPartial, snapshot, lastCounter, refused } = state
    const isOfNewKey = held.epoch > (snapshot?.epoch ?? firstEpoch)
    if (!(isOfNewKey || isLatestRefused()) || position === null || isPartial !== false || waiting.length > 0) return null
    if (laterKey && !isGivenUp(laterKey, Date.now())) return null
    if (isHeldBack(refused, held) || shared.refused([...new Set(shared.writes.map(({ record }) => record))]).length > 0) return null
    const others = await inTransaction('readonly', ['device', 'seen'], readHeld)
    const read = lastCounter > 0 ? withOwn(others, self, lastCounter) : others
    // Of a device that lost its place, what never came never will.
    if (held.body.devices.some(({ identifier, seen }) => !seen && (read.get(identifier)?.gaps.length ?? 0) > 0)) return null
    return { shared, position, covered: heldBut(read, refused), read, former: snapshot?.hash ?? null, isOfNewKey }
  })
