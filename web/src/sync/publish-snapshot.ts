import { recordsOfEntry } from '../changes.ts'
import { sha256 } from '../crypto/hash.ts'
import { hex, type Bytes } from '../crypto/bytes.ts'
import { recoveryIdentifier } from '../crypto/identifier.ts'
import { areEqual, type Keyring } from '../crypto/keyring.ts'
import { sealSnapshot } from '../crypto/snapshot.ts'
import { alone, inTransaction } from '../database.ts'
import { checkHeld, KeyringMoved, type OwnDevice } from '../device-store.ts'
import { change, readAll, readHeld, rememberedMillis } from '../journal-store.ts'
import { areAllHeld, coveredBy, isRefused, withoutOldRemovals, withOwn } from '../snapshot-store.ts'
import type { Overlay } from '../shared/shared.mjs'
import type { HeldCounters } from './counters.ts'
import { isGivenUp } from './later-key.ts'
import { StorageUnreachable } from './storage.ts'
import type { StoredSnapshot, VaultStorage } from './vault-storage.ts'

/** The epoch of the first vault key. A new vault has nothing to start from but its journal, which that key opens. */
const firstEpoch = 1

type PublishingStorage = Pick<VaultStorage, 'keyring' | 'readSince' | 'publishSnapshot' | 'skewMillis'>

/** The hash of the keyring under which each storage took no snapshot: what it refuses is not made and sent again by each exchange, but once the page is loaded again. */
const givenUp = new WeakMap<PublishingStorage, string>()

/**
 * Publishes a snapshot under the vault key of `held` when that key is new: whoever changed it does, for the devices that come to start from what they can open, and for the storage
 * to delete what the former key opens. To be done once all is read and sent. Nothing is published that may lack something: the storage would delete it 30 days later. It is due as
 * long as no snapshot of that key was merged or published here, wherever this browser is stopped.
 *
 * False when another keyring is in force. All is exchanged already: any other failure is none of the exchange.
 */
export async function publishSnapshot(storage: PublishingStorage, own: OwnDevice, held: Keyring): Promise<boolean> {
  const inForce = hex(held.hash)
  if (givenUp.get(storage) === inForce) return true
  try {
    // Another tab that does it is enough.
    return await navigator.locks.request('qorvel-snapshot', { ifAvailable: true }, async (lock) => !lock || (await publishIfDue(storage, own, held)))
  } catch (error) {
    if (error instanceof KeyringMoved) return false
    if (!(error instanceof StorageUnreachable)) givenUp.set(storage, inForce)
    return true
  }
}

async function publishIfDue(storage: PublishingStorage, own: OwnDevice, held: Keyring): Promise<boolean> {
  const here = await whatIsHere(own, held)
  if (!here) return true
  const { position, covered } = here
  const latest = async () => (await storage.readSince(held, position, { limit: 1 }))?.snapshot
  const there = await latest()
  // One of a later key: the next exchange follows it.
  if (there === undefined || !isToReplace(there, here, own, held)) return true
  const earliest = Date.now() + Math.min(0, storage.skewMillis ?? 0)
  const { writes, additions } = withoutOldRemovals(here.shared, earliest - rememberedMillis)
  const sealed = await sealSnapshot(held, own.identifier, own.signer, covered, recordsOfEntry({ fields: writes, entries: additions }))
  // Another device may have published one meanwhile.
  const now = await latest()
  if (now === undefined || !isSame(now, there)) return true
  if (!areEqual(await storage.keyring(), held.bytes)) return false
  if (!(await storage.publishSnapshot(sealed, position))) return true
  await inTransaction('readwrite', ['device'], async (store) => {
    await checkHeld(store, held)
    await change(store, { snapshot: { hash: sha256(sealed.header), epoch: held.epoch } })
  })
  return true
}

/** Whether the snapshot that is `there` is to leave its place: it is known here, or nobody can read it and nothing that it stood for is missing here. */
function isToReplace(there: StoredSnapshot | null, { covered, former }: Here, { identifier }: OwnDevice, held: Keyring): boolean {
  if (!there) return true
  if (isRefused(there.header)) {
    const stoodFor = coveredBy(there.header, held)
    return !stoodFor || areAllHeld(stoodFor, covered)
  }
  // One that was not merged here is another device's, which came first.
  return former !== null && areEqual(former, sha256(there.header)) && (held.body.signer === identifier || held.body.signer === recoveryIdentifier)
}

const isSame = (one: StoredSnapshot | null, other: StoredSnapshot | null): boolean => (one && other ? areEqual(one.header, other.header) : one === other)

/** The state, with what it stands for and how far the journal is read, all of one moment, then the hash of the snapshot that was merged last. */
type Here = { shared: Overlay; covered: HeldCounters; position: string; former: Bytes | null }

/** Null when no snapshot is due, or when something may be missing here. */
const whatIsHere = ({ identifier: self }: OwnDevice, held: Keyring): Promise<Here | null> =>
  alone(async () => {
    const { state, shared, waiting } = await readAll(held)
    const { position, laterKey, isPartial, snapshot, lastCounter } = state
    if (held.epoch <= (snapshot?.epoch ?? firstEpoch) || position === null || isPartial !== false || waiting.length > 0) return null
    if (laterKey && !isGivenUp(laterKey, Date.now())) return null
    const others = await inTransaction('readonly', ['device', 'seen'], readHeld)
    const covered = lastCounter > 0 ? withOwn(others, self, lastCounter) : others
    // Of a device that lost its place, what never came never will.
    if (held.body.devices.some(({ identifier, seen }) => !seen && (covered.get(identifier)?.gaps.length ?? 0) > 0)) return null
    return { shared, position, covered, former: snapshot?.hash ?? null }
  })
