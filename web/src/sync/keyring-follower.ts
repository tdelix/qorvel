import type { Bytes } from '../crypto/bytes.ts'
import { recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import { areEqual, Keyring, SealedKeyring, type KeptKeyring, type KeyringReader } from '../crypto/keyring.ts'
import { endOfFork, readBranch, type KeyringBranch } from '../crypto/keyring-branch.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import { KeyringMoved } from '../device-store.ts'
import type { VaultStorage } from './vault-storage.ts'

/** Why nothing is to be read or written any more: the keyring of the storage is not one that this device can go on with by itself. */
export type KeyringIssue =
  /** This device has no place in it any more: `devices` names who left it out, none for the 24 words. If nobody of the household did that, the 24 words take the vault back. */
  | { kind: 'leftOut'; devices: Identifier[] }
  /** Two devices changed the vault without knowing of one another, and nothing that this device may settle alone tells who is right: the 24 words do. */
  | { kind: 'wordsNeeded' }
  /** The right one brings back `devices`, that this one knows as taken out: the user is to say whether it is so, for the keyring of `hash` and no other. */
  | { kind: 'returned'; devices: Identifier[]; hash: Bytes }
  /** It is of before the one held here: the storage was put back from a copy, or was not told of the last change. */
  | { kind: 'earlier' }
  /** It is missing, or is not one: whoever could write to the storage put anything there. */
  | { kind: 'unreadable' }

export type Followed = {
  /** The last one that this device can take, which is the one held when there is none. */
  keyring: Keyring
  /** Those to keep, whatever `issue` says, in the place of what this device kept after the version `common`. The key of the last one, `keyring`, alone is open. */
  taken: Keyring[]
  /** The version of the last keyring held here that stays. Before that of the one held, another branch won: what was sealed under the keys given up is to be sealed again. */
  common: number
  /** Null when `keyring` is in force. */
  issue: KeyringIssue | null
}

export type Holding = {
  held: Keyring
  /** Every keyring this device accepted, `held` included, by which the last one in common with another branch is found. */
  kept: KeptKeyring[]
  reader: KeyringReader
  /** The hash of the keyring whose returning devices the user agreed to. */
  allowed?: Uint8Array
}

type Source = Pick<VaultStorage, 'keyring' | 'keyringVersion'>

/**
 * Goes from the keyring held to the one in force, one version after the other, each checked against the one before, or to the branch that wins when the
 * two do not follow one another. To be done before anything is read or written. The caller closes `keyring`, as it does the one held. Fails with
 * `KeyringMoved` when the last one kept is not the one held any more: another tab accepted one meanwhile.
 */
export async function followKeyring(storage: Source, { held, kept, reader, allowed }: Holding): Promise<Followed> {
  const last = kept.at(-1)
  if (!last || !areEqual(last.hash, held.hash)) throw new KeyringMoved()
  const taken: Keyring[] = []
  const inForce = await storage.keyring()
  if (areEqual(inForce, held.bytes)) return { keyring: held, taken, common: held.version, issue: null }
  const inForceVersion = versionOf(inForce)
  if (inForceVersion === null) return { keyring: held, taken, common: held.version, issue: { kind: 'unreadable' } }
  const versionAt = async (version: number) => (version === inForceVersion ? inForce : storage.keyringVersion(version))
  let keyring = held
  try {
    while (keyring.version < inForceVersion) {
      const bytes = await versionAt(keyring.version + 1)
      if (!bytes) return { keyring, taken, common: held.version, issue: { kind: 'unreadable' } }
      const next = await openNext(keyring, bytes, reader)
      if (!next) break
      if (keyring !== held) keyring.close()
      taken.push(next)
      keyring = next
    }
    if (areEqual(keyring.bytes, inForce)) return { keyring, taken, common: held.version, issue: null }
    const fork = await forkFrom(keyring, [...kept, ...taken], { versionAt, inForceVersion, reader, allowed })
    if ('kind' in fork) return { keyring, taken, common: held.version, issue: fork }
    if (keyring !== held) keyring.close()
    return { keyring: fork.taken.at(-1)!, taken: [...taken.filter(({ version }) => version <= fork.common), ...fork.taken], common: Math.min(held.version, fork.common), issue: null }
  } catch (error) {
    if (keyring !== held) keyring.close()
    throw error
  }
}

type Fork = { versionAt(version: number): Promise<Uint8Array | null>; inForceVersion: number; reader: KeyringReader; allowed: Uint8Array | undefined }

/** What parts `held` from the keyring in force: the branch to take in the place of what came after `common`, or why there is none to take. */
async function forkFrom(held: Keyring, kept: KeptKeyring[], { versionAt, inForceVersion, reader, allowed }: Fork): Promise<{ common: number; taken: Keyring[] } | KeyringIssue> {
  const shared = await lastShared(kept, Math.min(held.version, inForceVersion), versionAt)
  if (!shared) return { kind: 'unreadable' }
  if (shared.version === inForceVersion) return { kind: 'earlier' }
  const chain: Uint8Array[] = []
  for (let version = shared.version + 1; version <= inForceVersion; version++) {
    const bytes = await versionAt(version)
    if (!bytes) return { kind: 'unreadable' }
    chain.push(bytes)
  }
  const common = await Keyring.reopen(shared.bytes, shared.hash, held.vault, reader)
  let theirs: KeyringBranch | null = null
  let isTaken = false
  try {
    theirs = await readBranch(common, chain, reader)
    if (!theirs) return { kind: 'unreadable' }
    // Whatever wins, the storage takes another branch than its own from the words alone.
    if (held.version > common.version && endOfFork(await ownBranch(common, kept, reader), theirs) !== 'theirs') return { kind: 'wordsNeeded' }
    if (!theirs.keyrings) return { kind: 'leftOut', devices: theirs.author === recoveryIdentifier ? [] : [theirs.author] }
    const issue = returningIn(theirs.keyrings.at(-1)!, held, allowed)
    if (issue) return issue
    isTaken = true
    return { common: common.version, taken: theirs.keyrings }
  } finally {
    common.close()
    if (!isTaken) theirs?.keyrings?.at(-1)!.close()
  }
}

/** The last keyring kept here that the storage has too, from `version` down; null when it has none of them. */
async function lastShared(kept: KeptKeyring[], version: number, versionAt: Fork['versionAt']): Promise<KeptKeyring | null> {
  for (const one of kept.toReversed()) {
    if (one.version > version) continue
    const bytes = await versionAt(one.version)
    if (bytes && areEqual(bytes, one.bytes)) return one
  }
  return null
}

/** What this device accepted after `common`. It was checked then: that it does not hold any more is no matter of the storage. */
async function ownBranch(common: Keyring, kept: KeptKeyring[], reader: KeyringReader): Promise<KeyringBranch> {
  const later = kept.filter(({ version }) => version > common.version).map(({ bytes }) => bytes)
  const ours = await readBranch(common, later, reader)
  if (!ours) throw new RefusedBytes('chain')
  ours.keyrings?.at(-1)!.close()
  return ours
}

function returningIn(next: Keyring, held: Keyring, allowed: Uint8Array | undefined): KeyringIssue | null {
  const gone = held.body.devices.filter(({ seen }) => seen).map(({ identifier }) => identifier)
  const devices = next.body.devices.filter(({ identifier, seen }) => !seen && gone.includes(identifier)).map(({ identifier }) => identifier)
  if (devices.length === 0 || (allowed && areEqual(allowed, next.hash))) return null
  return { kind: 'returned', devices, hash: next.hash }
}

/** Null when `bytes` are not even formed as a keyring. */
function versionOf(bytes: Uint8Array): number | null {
  try {
    return new SealedKeyring(bytes).version
  } catch (error) {
    if (error instanceof RefusedBytes) return null
    throw error
  }
}

async function openNext(keyring: Keyring, bytes: Uint8Array, reader: KeyringReader): Promise<Keyring | null> {
  try {
    return await keyring.openNext(bytes, reader)
  } catch (error) {
    if (error instanceof RefusedBytes) return null
    throw error
  }
}
