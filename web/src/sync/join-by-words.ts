import { randomBytes, type Bytes } from '../crypto/bytes.ts'
import { sha256 } from '../crypto/hash.ts'
import { identifierOf, recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import { entryEpoch, openEntry } from '../crypto/journal-entry.ts'
import { Keyring, SealedKeyring } from '../crypto/keyring.ts'
import type { KeyringDevice } from '../crypto/keyring-body.ts'
import { isOrigin } from '../crypto/origin.ts'
import { readRecoveryWords, type Reading } from '../crypto/recovery-code.ts'
import { RecoveryKeys } from '../crypto/recovery-keys.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import type { Secret } from '../crypto/secret.ts'
import { signedEpoch } from '../crypto/signed.ts'
import { openSnapshotHeader } from '../crypto/snapshot.ts'
import { recipientOf } from '../crypto/x25519.ts'
import { done, inTransaction, type Stores } from '../database.ts'
import { keptKeyrings } from '../device-store.ts'
import { countersOf, type HeldCounters } from './counters.ts'
import { recoveryStorage, type RecoveryStorage } from './recovery-storage.ts'
import { StorageRefusal } from './storage.ts'
import type { JournalPage, VaultStorage } from './vault-storage.ts'

/** Why the 24 words lead to no vault. `notTheVault`: the storage has one for them, but its keyrings are not those that these words sign. */
export type WordsIssue = Exclude<Reading, { kind: 'valid' }> | { kind: 'hasVault' | 'unusableOrigin' | 'unknownWords' | 'notTheVault' }

type OpenStorage = ReturnType<RecoveryStorage['open']>

const triesName = 'joinTries'

/**
 * Finds the vault of the 24 words, `typed` by the user, on the storage at `origin`. Nothing is signed, and nothing is written of the vault: its devices are to
 * be shown first. Wrong words are told before anything is asked. The words never leave this page, nor any key that they give but their token for this
 * storage alone.
 *
 * Each call asks for a place under a new identifier: the answer may be lost, and with it a token that the storage does not give twice. Those that led nowhere are
 * kept, for `takeOut` to rid the vault of the ones it may have taken in.
 */
export async function findByWords(typed: string, origin: string, storage: RecoveryStorage = recoveryStorage): Promise<WordsVault | WordsIssue> {
  const read = readRecoveryWords(typed)
  if (read.kind !== 'valid') return read
  const words = new RecoveryKeys(read.entropy)
  read.entropy.close()
  const held: { close(): void }[] = [words]
  let isGiven = false
  try {
    if (!isOrigin(origin)) return { kind: 'unusableOrigin' }
    if ((await keptKeyrings()).length > 0) return { kind: 'hasVault' }
    const wordsToken = words.storeToken(origin)
    held.push(wordsToken)
    const vault = await storage.findVault(wordsToken)
    if (!vault) return { kind: 'unknownWords' }
    const identifier = identifierOf(randomBytes(16))
    const former = await addTry(identifier)
    const deviceToken = await storage.addDevice(vault, identifier, wordsToken)
    held.push(deviceToken)
    const opened = storage.open(vault, deviceToken)
    const keyring = await inForce(opened, vault, words)
    if (!keyring) return { kind: 'notTheVault' }
    held.push(keyring)
    isGiven = true
    return new WordsVault({ identifier, deviceToken, wordsToken, words, keyring, storage: opened, former }, held)
  } finally {
    if (!isGiven) held.forEach((one) => one.close())
  }
}

/** Keeps the identifier before the storage hears of it, and gives those of before. */
const addTry = (identifier: Identifier): Promise<Set<Identifier>> =>
  inTransaction('readwrite', ['device'], async (store) => {
    const former = (await done<Identifier[] | undefined>(store('device').get(triesName))) ?? []
    await done(store('device').put([...former, identifier], triesName))
    return new Set(former)
  })

/** To be called in the transaction that keeps the keyring in which this device has its place. */
export const forgetTries = (store: Stores): Promise<undefined> => done(store('device').delete(triesName))

/**
 * The keyring in force, read from the last one that the words signed up, each checked against the one before. Null when the words signed none, or when one that
 * follows does not follow.
 */
async function inForce(storage: OpenStorage, vault: Identifier, words: RecoveryKeys): Promise<Keyring | null> {
  const last = await storage.keyring()
  let current: Keyring | null = null
  const sealing = words.sealingPair()
  try {
    const { version } = new SealedKeyring(last)
    for (let from = version; !current; from--) {
      const bytes = from === version ? last : from > 0 ? await storage.keyringVersion(from) : null
      if (!bytes) return null
      current = await Keyring.openWithWords(bytes, vault, words).catch(orRefused)
    }
    const reader = { identifier: recoveryIdentifier, recipient: recipientOf(sealing.privateKey) }
    while (current.version < version) {
      const before: Keyring = current
      current = null
      try {
        const bytes = await storage.keyringVersion(before.version + 1)
        current = bytes && (await before.openNext(bytes, reader).catch(orRefused))
      } finally {
        before.close()
      }
      if (!current) return null
    }
    return current
  } catch (error) {
    current?.close()
    return orRefused(error)
  } finally {
    sealing.privateKey.close()
  }
}

function orRefused(error: unknown): null {
  if (error instanceof RefusedBytes) return null
  throw error
}

/** What the journal says of the devices that lose their place. */
export type LeavingEntries = {
  /** What was read of each of them, for the keyring that takes them out. */
  seen: HeldCounters
  /** The hash of the header of the latest snapshot when one of them made it, null otherwise: whoever joins takes it all the same. */
  snapshot: Bytes | null
}

type Found = {
  /** This device, in the keyring that is to add it. */
  identifier: Identifier
  deviceToken: Secret
  wordsToken: Secret
  words: RecoveryKeys
  keyring: Keyring
  storage: OpenStorage
  former: Set<Identifier>
}

/** The vault that the 24 words found, with their keys until it is closed. */
export class WordsVault {
  readonly kind = 'found'
  readonly found: Found
  readonly #held: { close(): void }[]

  constructor(found: Found, held: { close(): void }[]) {
    this.found = found
    this.#held = held
  }

  /** Those that have their place, for the user to look at before the words sign what follows, but for what this very browser left there by a try that was cut. */
  get devices(): KeyringDevice[] {
    return this.#active.filter(({ identifier }) => !this.found.former.has(identifier))
  }

  /**
   * Takes the place of `without`, some of `devices`, away: on the storage first, for them to write nothing more, then by counting what the journal has of them. What
   * this browser left there goes too. The keyring that says so is still to be signed; nothing is written here.
   */
  async takeOut(without: Set<Identifier>): Promise<LeavingEntries> {
    const { former, storage, keyring } = this.found
    const names = new Set(this.devices.map(({ identifier }) => identifier))
    if ([...without].some((name) => !names.has(name))) throw new RangeError('not a device of this vault')
    const leaving = new Set(this.#active.map(({ identifier }) => identifier).filter((name) => without.has(name) || former.has(name)))
    for (const name of leaving) await storage.dropDevice(name)
    return leaving.size === 0 ? { seen: new Map(), snapshot: null } : leavingEntries(leaving, keyring, storage)
  }

  close(): void {
    this.#held.forEach((one) => one.close())
  }

  get #active(): KeyringDevice[] {
    return this.found.keyring.body.devices.filter(({ seen }) => !seen)
  }
}

/**
 * Reads the whole journal for what it has of `leaving`. Nothing is applied, and what cannot be read is not counted. Of what a snapshot stands for, only the word
 * of a device that stays is taken: one that leaves could count what it is still to write.
 */
async function leavingEntries(leaving: Set<Identifier>, keyring: Keyring, storage: Pick<VaultStorage, 'readSince'>): Promise<LeavingEntries> {
  const keys = new Map<number, Secret | null>()
  const vaultKeyOf = (epoch: number): Secret => {
    if (!keys.has(epoch)) keys.set(epoch, keyring.vaultKeyOf(epoch))
    const key = keys.get(epoch)
    if (!key) throw new RefusedBytes('epoch')
    return key
  }
  const publicKeyOf = (author: Identifier) => keyring.body.devices.find(({ identifier }) => identifier === author)?.signingKey ?? null
  const orNull = <Opened>(open: () => Opened): Opened | null => {
    try {
      return open()
    } catch (error) {
      return orRefused(error)
    }
  }
  try {
    const counters = new Map<Identifier, number[]>()
    let latest: JournalPage['snapshot'] = null
    for (let position: string | null = null, hasMore = true; hasMore; ) {
      const page: JournalPage = (await storage.readSince(keyring, position, { isKeyringLast: true }))!
      for (const sealed of page.entries) {
        const entry = orNull(() => openEntry(sealed, keyring.vault, vaultKeyOf(entryEpoch(sealed)), publicKeyOf))
        if (entry && leaving.has(entry.author)) counters.set(entry.author, [...(counters.get(entry.author) ?? []), entry.counter])
      }
      latest = page.snapshot ?? latest
      // It would be asked the same thing again and again.
      if (page.hasMore && page.cursor === position) throw new StorageRefusal(200)
      ;({ cursor: position, hasMore } = page)
    }
    const seen = new Map([...counters].map(([author, all]) => [author, countersOf(all)]))
    const header = latest && orNull(() => openSnapshotHeader(latest.header, keyring.vault, vaultKeyOf(signedEpoch(latest.header)), publicKeyOf))
    if (header && leaving.has(header.author)) return { seen, snapshot: sha256(latest!.header) }
    for (const [author, covered] of header?.covered ?? []) if (leaving.has(author)) seen.set(author, covered)
    return { seen, snapshot: null }
  } finally {
    for (const key of keys.values()) key?.close()
  }
}
