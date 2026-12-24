import { randomBytes, type Bytes } from '../crypto/bytes.ts'
import { publicKeyBytes, type DeviceKeys } from '../crypto/device-keys.ts'
import { signerOf } from '../crypto/ed25519.ts'
import { sha256 } from '../crypto/hash.ts'
import { identifierOf, recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import { entryEpoch, openEntry } from '../crypto/journal-entry.ts'
import { areEqual, Keyring, SealedKeyring } from '../crypto/keyring.ts'
import { revoked, type KeyringDevice } from '../crypto/keyring-body.ts'
import { nextKeyring } from '../crypto/keyring-writer.ts'
import { isOrigin } from '../crypto/origin.ts'
import { readRecoveryWords, type Reading } from '../crypto/recovery-code.ts'
import { RecoveryKeys } from '../crypto/recovery-keys.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import type { Secret } from '../crypto/secret.ts'
import { signedEpoch } from '../crypto/signed.ts'
import { openSnapshotHeader } from '../crypto/snapshot.ts'
import { deviceRecipient, recipientOf } from '../crypto/x25519.ts'
import { inTransaction } from '../database.ts'
import { drawNextKeys, keptKeyrings, openOwnDevice, type OwnDevice } from '../device-store.ts'
import { readHeld } from '../journal-store.ts'
import { takeOver, takePlace } from '../place-store.ts'
import { mayPass } from './ask-until.ts'
import { countersOf, joined, type HeldCounters } from './counters.ts'
import { addTry, holdAlone, leftIn, type Tries } from './join-tries.ts'
import { openKeptStorage } from './kept-storage.ts'
import { recoveryStorage, type RecoveryStorage } from './recovery-storage.ts'
import { StorageRefusal } from './storage.ts'
import type { JournalPage, VaultStorage } from './vault-storage.ts'

/** Why the 24 words lead to no vault. */
export type WordsIssue =
  | Exclude<Reading, { kind: 'valid' }>
  | {
      kind:
        | 'hasVault'
        /** This browser is left out of a vault, which is that of other words: what it has not sent is for that one alone. */
        | 'otherVault'
        /** Another tab is joining a vault. */
        | 'busy'
        | 'unusableOrigin'
        | 'unknownWords'
        /** The storage has a vault for them, but its keyrings are not those that these words sign. */
        | 'notTheVault'
        | 'away'
    }

/** Why this browser has no place in the vault found, of which nothing is written here then. */
export type JoinIssue =
  /** Its devices changed since they were shown: they are to be looked at again. */
  | 'changed'
  /** The storage gives no answer, and may have taken the change all the same: the next try takes that place out. */
  | 'away'
  | 'notKept'

type OpenStorage = ReturnType<RecoveryStorage['open']>

const platform = 'web'

type Options = {
  /** Whether this browser lost its place in the vault that it has, which the user is to have been told: that place alone is given up for the new one. */
  isOut?: boolean
  storage?: RecoveryStorage
}

/**
 * Finds the vault of the 24 words, `typed` by the user, on the storage at `origin`. Nothing is signed, and nothing is written of the vault: its devices are to
 * be shown first. Wrong words are told before anything is asked. The words never leave this page, nor any key that they give but their token for this
 * storage alone. One tab at a time joins a vault, until what this gives is closed.
 *
 * Each call asks for a place under a new identifier and new keys: the answer may be lost, and with it a token that the storage does not give twice. Those that led nowhere are
 * kept, for `join` to rid the vault of the ones it may have taken in.
 */
export async function findByWords(typed: string, origin: string, { isOut = false, storage = recoveryStorage }: Options = {}): Promise<WordsVault | WordsIssue> {
  const read = readRecoveryWords(typed)
  if (read.kind !== 'valid') return read
  const words = new RecoveryKeys(read.entropy)
  read.entropy.close()
  const held: { close(): void }[] = [words]
  let isGiven = false
  try {
    if (!isOrigin(origin)) return { kind: 'unusableOrigin' }
    const release = await holdAlone()
    if (!release) return { kind: 'busy' }
    held.unshift({ close: release })
    if (!isOut && (await keptKeyrings()).length > 0) return { kind: 'hasVault' }
    const own = await openOwnDevice()
    if (own) held.push(own.keyring)
    const wordsToken = words.storeToken(origin)
    held.push(wordsToken)
    const vault = await storage.findVault(wordsToken)
    if (!vault) return { kind: 'unknownWords' }
    if (own && own.keyring.vault !== vault) return { kind: 'otherVault' }
    const [identifier, keys] = [identifierOf(randomBytes(16)), await drawNextKeys()]
    const former = new Map(await addTry(identifier, await publicKeyBytes(keys.signing)))
    // The place that it lost goes as that of a former try does.
    if (own) former.set(own.identifier, own.keyring.body.devices.find((device) => device.identifier === own.identifier)!.signingKey)
    const deviceToken = await storage.addDevice(vault, identifier, wordsToken)
    held.push(deviceToken)
    const opened = storage.open(vault, deviceToken)
    const found = await inForce(opened, vault, words)
    if (!found) return { kind: 'notTheVault' }
    held.push(found.keyring)
    isGiven = true
    return new WordsVault({ ...found, identifier, keys, deviceToken, wordsToken, words, own, storage: opened, recovery: storage, former }, held)
  } catch (error) {
    if (mayPass(error)) return { kind: 'away' }
    throw error
  } finally {
    if (!isGiven) letGo(held)
  }
}

/** The lock, which is the first one, goes last. */
const letGo = (held: { close(): void }[]) => held.splice(0).reverse().forEach((one) => one.close())

/** Where the words go on from, and `last`, the keyring that the storage had in force. */
type Start = { keyring: Keyring; last: Bytes }

/**
 * The keyring in force, read from the last one that the words signed up, each checked against the one before. Null when the words signed none, or when one that
 * follows does not follow. What the words go on from is decided here alone.
 */
async function inForce(storage: OpenStorage, vault: Identifier, words: RecoveryKeys): Promise<Start | null> {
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
    return { keyring: current, last }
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
  keys: DeviceKeys
  deviceToken: Secret
  wordsToken: Secret
  words: RecoveryKeys
  /** The device that this browser is, when it was left out. */
  own: OwnDevice | null
  storage: OpenStorage
  recovery: RecoveryStorage
  former: Tries
} & Start

/** The vault that the 24 words found, with their keys until it is closed. */
export class WordsVault {
  readonly kind = 'found'
  readonly found: Found
  #state: 'found' | 'joining' | 'closed' = 'found'
  readonly #held: { close(): void }[]

  constructor(found: Found, held: { close(): void }[]) {
    this.found = found
    this.#held = held
  }

  /** Those that have their place, for the user to look at before the words sign what follows, but for what this very browser left there: that goes by itself. */
  get devices(): KeyringDevice[] {
    const left = leftIn(this.found.keyring, this.found.former)
    return this.found.keyring.body.devices.filter(({ identifier, seen }) => !seen && !left.has(identifier))
  }

  /**
   * Takes the place of `without`, some of `devices`, away: on the storage first, for them to write nothing more, then by counting what the journal has of them. What
   * this browser left there goes too. The keyring that says so is still to be signed; nothing is written here.
   */
  async takeOut(without: ReadonlySet<Identifier>): Promise<LeavingEntries> {
    const { former, storage, keyring, own } = this.found
    const names = new Set(this.devices.map(({ identifier }) => identifier))
    if ([...without].some((name) => !names.has(name))) throw new RangeError('not a device of this vault')
    const leaving = new Set([...without, ...leftIn(keyring, former)])
    for (const name of leaving) await storage.dropDevice(name)
    if (leaving.size === 0) return { seen: new Map(), snapshot: null }
    const { seen, snapshot } = await leavingEntries(leaving, keyring, storage)
    if (!own) return { seen, snapshot }
    // What this browser read of them counts too, though the storage may have it no more.
    const read = await inTransaction('readonly', ['device', 'seen'], readHeld)
    const nothing = { max: 0, gaps: [] }
    return { seen: new Map([...leaving].map((name) => [name, joined(seen.get(name) ?? nothing, read.get(name) ?? nothing)])), snapshot }
  }

  /**
   * Makes this browser, `name`, a device of the vault, from which `without`, some of `devices`, lose their place: null when that is done, and its storage is gone on with. Nothing is
   * written here before the storage has the keyring that says so. It is closed once this ends, whatever came of it, and not before, though the user leaves the screen.
   */
  async join(name: string, without: ReadonlySet<Identifier> = new Set()): Promise<JoinIssue | null> {
    if (this.#state !== 'found') throw new Error('joined or closed already')
    this.#state = 'joining'
    const { identifier, storage } = this.found
    let issue: JoinIssue | null = 'notKept'
    try {
      issue = await this.#join(name, without)
    } catch (error) {
      if (error instanceof RangeError) throw error
      issue = mayPass(error) ? 'away' : 'notKept'
    } finally {
      // Nobody has its token from here on.
      if (issue) await storage.dropDevice(identifier).catch(() => {})
      this.#state = 'closed'
      letGo(this.#held)
    }
    // Whatever comes of the first exchange: the vault is here.
    if (!issue) openKeptStorage().catch(() => {})
    return issue
  }

  async #join(name: string, without: ReadonlySet<Identifier>): Promise<JoinIssue | null> {
    const { identifier, keys, deviceToken, words, keyring, storage, last, own } = this.found
    const leaving = new Set([...without, ...leftIn(keyring, this.found.former)])
    const { seen, snapshot } = await this.takeOut(without)
    const self: KeyringDevice = {
      ...{ identifier, name, platform, sealingKey: await publicKeyBytes(keys.sealing), signingKey: await publicKeyBytes(keys.signing) },
      ...{ addedBy: recoveryIdentifier, seen: null, later: {} },
    }
    const devices = keyring.body.devices.map((device) => (leaving.has(device.identifier) ? revoked(device, seen.get(device.identifier) ?? { max: 0, gaps: [] }) : device))
    const { publicKey, privateKey } = words.signingPair()
    let sealed: Bytes
    try {
      sealed = await nextKeyring(keyring, { ...signerOf(privateKey), identifier: recoveryIdentifier, publicKey }, [...devices, self], { isKeyDoubtful: true })
    } finally {
      privateKey.close()
    }
    // Read as any device will.
    const next = (await keyring.openNext(sealed, { identifier, recipient: await deviceRecipient(keys.sealing) }))!
    try {
      // The storage takes from the words what follows any version it has, and would set aside what another device changed since.
      if (!areEqual(await storage.keyring(), last)) return 'changed'
      if (snapshot) await takeOver(snapshot)
      if (!(await this.#publish(sealed))) return 'changed'
      await takePlace({ device: identifier, keys, taken: [keyring, next], token: deviceToken }, own)
      return null
    } finally {
      next.close()
    }
  }

  /** Whether `next` is in force. Asked of the storage too when it refuses, or when its answer is lost: the browser may have sent the request twice. */
  async #publish(next: Bytes): Promise<boolean> {
    const { recovery, keyring, wordsToken, storage } = this.found
    let failure: unknown = null
    const isTaken = await recovery.swapKeyring(keyring.vault, keyring.version, next, wordsToken).catch((error: unknown) => ((failure = error), false))
    if (isTaken) return true
    const last = await storage.keyring().catch((error: unknown) => Promise.reject(failure ?? error))
    if (areEqual(last, next)) return true
    if (failure) throw failure
    return false
  }

  /** Does nothing while it joins, which lets go by itself. */
  close(): void {
    if (this.#state !== 'found') return
    this.#state = 'closed'
    letGo(this.#held)
  }
}

/**
 * Reads the whole journal for what it has of `leaving`. Nothing is applied, and what cannot be read is not counted. Of what a snapshot stands for, only the word
 * of a device that stays is taken: one that leaves could count what it is still to write.
 */
async function leavingEntries(leaving: ReadonlySet<Identifier>, keyring: Keyring, storage: Pick<VaultStorage, 'readSince'>): Promise<LeavingEntries> {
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
