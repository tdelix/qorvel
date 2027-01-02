import { randomBytes, type Bytes } from '../crypto/bytes.ts'
import { publicKeyBytes, type DeviceKeys } from '../crypto/device-keys.ts'
import { signerOf } from '../crypto/ed25519.ts'
import { sha256 } from '../crypto/hash.ts'
import { identifierOf, recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import { entryEpoch, openEntry } from '../crypto/journal-entry.ts'
import { areEqual, haveSameKeys, isOfLaterFormat, Keyring, SealedKeyring } from '../crypto/keyring.ts'
import { revoked, type KeyringDevice, type SeenCounters } from '../crypto/keyring-body.ts'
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
import { isConfirmed, type Confirmed, type Doubt } from '../devices/confirmed.ts'
import { readHeld } from '../journal-store.ts'
import { askToRefuse, noteRefused, refusedBy, type Refused } from '../refused-store.ts'
import { noteTry, wantedOut, type TakenOut as TakenOutHere } from '../removal-store.ts'
import { takeOver, takePlace } from '../place-store.ts'
import { mayPass } from './ask-until.ts'
import { countersOf, joined, type HeldCounters } from './counters.ts'
import { addTry, formerChoice, holdAlone, leftIn, type PlacesChosen, type Tries } from './join-tries.ts'
import { owedTo } from '../pair/answers.ts'
import { openKeptStorage } from './kept-storage.ts'
import { recoveryStorage, type RecoveryStorage } from './recovery-storage.ts'
import type { Places } from './places.ts'
import { StorageRefusal } from './storage.ts'
import { takenOutBy, type TakenOut } from './taken-out.ts'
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
        /** A later version of the app wrote what the storage has. */
        | 'newerFormat'
        /** The words were changed since, as this browser knows and the storage does not: a copy of before was put back there. Nothing is to be signed with these. */
        | 'formerWords'
        | 'away'
    }

/** Why this browser has no place in the vault found, of which nothing is written here then. */
export type JoinIssue =
  /** Its devices changed since they were shown: they are to be looked at again. */
  | 'changed'
  /** The storage gives no answer, and may have taken the change all the same: the next try takes that place out. */
  | 'away'
  /** Those that the user took out have no access to the storage any more, which then did not take this browser, or did not answer: that is to be done again. */
  | 'othersOut'
  /** The storage did not answer when it was asked to refuse them, and may do so already. */
  | 'othersMayBeOut'
  /** They have no access any more, and this browser could not keep its place. */
  | 'othersOutNotKept'
  /** The storage cannot cut devices off all at once: nobody was, and nothing was signed. */
  | 'oldStorage'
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
    const start = await foundKeyring(opened, vault, words)
    if (typeof start === 'string') return { kind: start }
    held.push(start.keyring)
    const difference = own ? await comparedWithHeld(start, own, opened) : { isThere: false, revoked: new Map() }
    if (!difference) return { kind: 'formerWords' }
    const [chosen, wanted, refused] = [await formerChoice(), own ? await wantedOut() : { leaving: new Set<Identifier>(), takenOut: new Map() }, await refusedBy(vault)]
    isGiven = true
    return new WordsVault({ ...start, difference, identifier, keys, deviceToken, wordsToken, words, own, storage: opened, recovery: storage, former, formerChoice: chosen, wanted, refused }, held)
  } catch (error) {
    if (mayPass(error)) return { kind: 'away' }
    throw error
  } finally {
    if (!isGiven) letGo(held)
  }
}

/** The lock, which is the first one, goes last. */
const letGo = (held: { close(): void }[]) => held.splice(0).reverse().forEach((one) => one.close())

/**
 * The last `keyring` of a storage that holds, and `noise`, the first after it, that does not; null when it is in force. `served` has the bytes of every version read on the way, each
 * vouched for by the next one. `removers` has who signed the one by which each device lost its place on that way: it is not said of those that were out before.
 */
type Start = { keyring: Keyring; noise: Bytes | null; served: Map<number, Bytes>; removers: Map<Identifier, Identifier> }

/**
 * The last keyring that holds, read from the last one that the words signed up, each checked against the one before. One that is there and does not hold is noise, and so is all that follows
 * it: the token of a device is enough to put it there, and the words sign past it. One that is missing is not: what comes before it is not known to be the last.
 */
async function foundKeyring(storage: OpenStorage, vault: Identifier, words: RecoveryKeys): Promise<Start | 'notTheVault' | 'newerFormat'> {
  const inForce = await storage.keyringInForce()
  const at = (version: number) => (version === inForce.version ? inForce.bytes : storage.keyringVersion(version))
  const hint = inForce.wordsVersion
  let current: Keyring | null = null
  let isGiven = false
  const sealing = words.sealingPair()
  try {
    for (let version = hint ?? inForce.version; !current; version--) {
      const bytes = version >= 1 && version <= inForce.version ? await at(version) : null
      if (!bytes) return 'notTheVault'
      if (isOfLaterFormat(bytes)) return 'newerFormat'
      current = await Keyring.openWithWords(bytes, vault, words).catch(orRefused)
      // The storage says where the words start from: when that is false, nothing it says is to be believed.
      if (!current && hint !== null) return 'notTheVault'
    }
    const reader = { identifier: recoveryIdentifier, recipient: recipientOf(sealing.privateKey) }
    const served = new Map([[current.version, current.bytes]])
    const removers = new Map<Identifier, Identifier>()
    let noise: Bytes | null = null
    while (current.version < inForce.version && !noise) {
      const bytes = await at(current.version + 1)
      if (!bytes) return 'notTheVault'
      if (isOfLaterFormat(bytes)) return 'newerFormat'
      const next: Keyring | null = await current.openNext(bytes, reader).catch(orRefused)
      if (!next) noise = bytes
      else {
        const active = new Set(current.body.devices.filter(({ seen }) => !seen).map(({ identifier }) => identifier))
        for (const { identifier, seen } of next.body.devices) if (seen && active.has(identifier)) removers.set(identifier, next.body.signer)
        current.close()
        current = next
        served.set(next.version, next.bytes)
      }
    }
    isGiven = true
    return { keyring: current, noise, served, removers }
  } finally {
    sealing.privateKey.close()
    if (!isGiven) current?.close()
  }
}

/** What this browser holds of a vault and that the storage does not show, if it `isThere`. `revoked` are the devices that have no place there. */
type HeldDifference = { isThere: boolean; revoked: ReadonlyMap<Identifier, SeenCounters> }

/**
 * What tells `found` from the keyrings that this browser, `own`, took of the same vault; null when the typed words are the former ones, which the storage alone still takes. The bytes
 * are compared with those that were checked, never with what the storage says when it is asked again: it could say anything then.
 */
async function comparedWithHeld({ keyring, served }: Start, own: OwnDevice, storage: OpenStorage): Promise<HeldDifference | null> {
  let isWhole = true
  /** The bytes of `version` that the found keyring follows from. */
  const servedAt = async (version: number): Promise<Bytes | null> => {
    if (version > keyring.version) return null
    for (let lowest = Math.min(...served.keys()); lowest > version && isWhole; lowest--) {
      const bytes = await storage.keyringVersion(lowest - 1)
      isWhole = bytes !== null && areEqual(sha256(bytes), new SealedKeyring(served.get(lowest)!).previousHash)
      if (isWhole) served.set(lowest - 1, bytes!)
    }
    return served.get(version) ?? null
  }
  const held = await keptKeyrings()
  let common = held.length - 1
  for (; common >= 0; common--) {
    const bytes = await servedAt(held[common]!.version)
    if (bytes && areEqual(bytes, held[common]!.bytes)) break
  }
  if (common === held.length - 1) return { isThere: false, revoked: new Map() }
  const { recovery, devices } = own.keyring.body
  // The words were changed on the side of this browser: those typed are the ones of before, unless they were changed on the other side too.
  if (!haveSameKeys(recovery, keyring.body.recovery) && held.slice(common + 1).some(({ bytes }) => new SealedKeyring(bytes).isSignedTwice)) {
    const { bytes, hash } = held[common] ?? {}
    const before = bytes ? await Keyring.reopen(bytes, hash!, keyring.vault, own.reader).catch(orRefused) : null
    before?.close()
    if (!before || haveSameKeys(before.body.recovery, keyring.body.recovery)) return null
  }
  return { isThere: true, revoked: new Map(devices.flatMap(({ identifier, seen }) => (seen ? [[identifier, seen] as const] : []))) }
}

function orRefused(error: unknown): null {
  if (error instanceof RefusedBytes) return null
  throw error
}

/** What the journal says of the devices that lose their place. */
export type LeavingEntries = {
  /** What was read of each of them, for the keyring that takes them out. */
  seen: HeldCounters
  /** The hash of the header of the latest snapshot that can be read when one of them made it, null otherwise: whoever joins takes it all the same. */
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
  /** What the user said by the last of these tries, which may have been for another vault. */
  formerChoice: PlacesChosen | null
  /** Those that the user took out by that device, whether they are out or not. */
  wanted: { leaving: ReadonlySet<Identifier>; takenOut: TakenOutHere }
  refused: Refused
  /** What that device knew of the vault and that the storage does not show. */
  difference: HeldDifference
} & Omit<Start, 'served'>

/** The vault that the 24 words found, with their keys until it is closed. */
export class WordsVault implements Places {
  readonly kind = 'found'
  readonly here = null
  readonly gone = []
  readonly guests: ReadonlySet<Identifier> = new Set()
  readonly found: Found
  #state: 'found' | 'joining' | 'closed' = 'found'
  /** Whether some that the user took out are cut off, whatever comes next: `maybe` while the storage has not said that it did so. */
  #areOthersOut: boolean | 'maybe' = false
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

  get known(): KeyringDevice[] {
    return this.found.keyring.body.devices
  }

  get isBack(): boolean {
    return this.found.own !== null
  }

  /** The storage has keyrings after this one that no device reads: what was changed there last is not known, and a device that was taken out may be in `devices` again. */
  get isEndUnreadable(): boolean {
    return this.found.noise !== null
  }

  /** The storage does not have what this browser last knew of the vault: it shows less, or something else. */
  get isUnlikeHeld(): boolean {
    return this.found.difference.isThere
  }

  /** Those of `devices` that had no place any more in what this browser last knew of the vault. */
  get returning(): Set<Identifier> {
    return new Set(this.devices.map(({ identifier }) => identifier).filter((name) => this.found.difference.revoked.has(name)))
  }

  /** Which device took this browser out, when a device did and the storage shows it. */
  get takenOut(): TakenOut | null {
    const { own, removers, keyring } = this.found
    const remover = own && removers.get(own.identifier)
    if (!remover) return null
    const taken = takenOutBy(remover, own.identifier, keyring.body)
    const names = new Set(this.devices.map(({ identifier }) => identifier))
    return taken && { ...taken, suspects: new Set([...taken.suspects].filter((name) => names.has(name))), letInBy: taken.letInBy.filter((name) => names.has(name)) }
  }

  get own(): Identifier | null {
    return this.found.own?.identifier ?? null
  }

  get confirmed(): Confirmed {
    return this.formerChoice?.confirmed ?? new Set()
  }

  /** Those that are back are refused as well: whoever took them out had the storage do so. */
  get refused(): Refused {
    const { sure, maybe } = this.found.refused
    const names = this.devices.map(({ identifier }) => identifier)
    const all = new Set([...this.returning, ...names.filter((name) => sure.has(name))])
    return { sure: all, maybe: new Set(names.filter((name) => maybe.has(name) && !all.has(name))) }
  }

  /** Of this vault alone: another one may have the same devices. */
  private get formerChoice(): PlacesChosen | null {
    const { formerChoice, keyring } = this.found
    return formerChoice?.vault === keyring.vault ? formerChoice : null
  }

  /** Those of `devices` that the user took out by a former try, which came to nothing, or before this browser lost its place: the storage may refuse them already. */
  get chosen(): Set<Identifier> {
    const isWanted = (name: Identifier) => this.formerChoice?.leaving.has(name) || this.found.wanted.leaving.has(name)
    return new Set(this.devices.map(({ identifier }) => identifier).filter(isWanted))
  }

  get said(): Set<Identifier> {
    const isAlong = (name: Identifier) => this.formerChoice?.along?.has(name) && !this.found.wanted.leaving.has(name)
    return new Set([...this.chosen].filter((name) => !isAlong(name)))
  }

  get outSince(): Set<Identifier> {
    const { leaving, takenOut } = this.found.wanted
    const isWanted = (name: Identifier) => this.formerChoice?.leaving.has(name) || leaving.has(name) || takenOut.has(name)
    return new Set(this.known.filter(({ identifier, seen }) => seen && isWanted(identifier)).map(({ identifier }) => identifier))
  }

  /** Those of `chosen` that need no other answer past what nobody reads: not one that nothing was said of, and none once a device came or went, as the user looked at other ones. */
  get answered(): Set<Identifier> {
    const { devices, said, formerChoice } = this
    const shown = formerChoice?.shown
    if (shown?.size !== devices.length || !devices.every(({ identifier }) => shown.has(identifier))) return new Set()
    return new Set([...said].filter((name) => formerChoice!.leaving.has(name)))
  }

  /** Those of `devices` that lose their place unless the user says otherwise: all of them past what nobody reads, as nothing tells who put it there. */
  get leaving(): Set<Identifier> {
    const { devices, chosen, doubted, guestsLeft } = this
    const names = devices.map(({ identifier }) => identifier)
    if (this.isEndUnreadable) return new Set(names)
    return new Set(names.filter((name) => chosen.has(name) || doubted.has(name) || guestsLeft.has(name)))
  }

  /** Past what nobody reads, each is to be answered for, and none goes with another. */
  get along(): Set<Identifier> {
    if (this.isEndUnreadable) return new Set()
    const { said, doubted, guestsLeft } = this
    return new Set([...guestsLeft].filter((name) => !doubted.has(name) && !said.has(name)))
  }

  /** Those of `devices` that are in doubt whoever loses its place, and that no yes was said of for that. */
  private get doubted(): Set<Identifier> {
    const suspects = [...(this.takenOut?.suspects ?? [])]
    const isRemover = (name: Identifier) => name === this.takenOut?.by.identifier
    const isIn = (doubt: Doubt, names: Iterable<Identifier>) => [...names].filter((name) => !isConfirmed(this.confirmed, name, doubt))
    return new Set([...isIn('returning', this.returning), ...isIn('remover', suspects.filter(isRemover)), ...isIn('suspect', suspects.filter((name) => !isRemover(name)))])
  }

  /** Those that came by one that the user wanted out, one that came since as the others, and that were not kept all the same. */
  private get guestsLeft(): Set<Identifier> {
    const { said, outSince, confirmed } = this
    const { takenOut } = this.found.wanted
    // One that was kept before was so for the one that is told with it alone.
    const left = [...new Set([...said, ...outSince])].flatMap((device) => [...owedTo(this, [device])].filter((name) => !takenOut.get(device)?.has(name)))
    return new Set(left.filter((name) => !isConfirmed(confirmed, name, 'guest')))
  }

  /**
   * Takes the place of `without`, some of `devices`, away: on the storage first, for them to write nothing more, then by counting what the journal has of them. What
   * this browser left there goes too, and so does everyone that the keyring does not name: whoever put noise there may have let in as many as it takes to put more, had they been cut off
   * one by one. The keyring that says so is still to be signed, in the place of the one of hash `inForce`; nothing is written here.
   */
  async takeOut(without: ReadonlySet<Identifier>): Promise<(LeavingEntries & { inForce: Bytes }) | 'changed' | 'oldStorage'> {
    const { former, storage, recovery, keyring, noise, own, difference, identifier, wordsToken } = this.found
    const names = new Set(this.devices.map(({ identifier }) => identifier))
    if ([...without].some((name) => !names.has(name))) throw new RangeError('not a device of this vault')
    const leaving = new Set([...without, ...leftIn(keyring, former)])
    const staying = keyring.body.devices.filter(({ identifier: name, seen }) => !seen && !leaving.has(name)).map((device) => device.identifier)
    this.#areOthersOut = without.size > 0 && 'maybe'
    const keepOnly = () => recovery.keepOnly(keyring.vault, [...staying, identifier], keyring, noise, wordsToken)
    const inForce = await askToRefuse(keyring.vault, leaving, keepOnly, (answer) => typeof answer !== 'string')
    this.#areOthersOut = without.size > 0 && typeof inForce !== 'string'
    if (typeof inForce === 'string') return inForce
    if (leaving.size === 0) return { seen: new Map(), snapshot: null, inForce }
    const { seen, snapshot } = await leavingEntries(leaving, difference.revoked, keyring, storage)
    if (!own) return { seen, snapshot, inForce }
    // What this browser read of them counts too, though the storage may have it no more.
    const read = await inTransaction('readonly', ['device', 'seen'], readHeld)
    const nothing = { max: 0, gaps: [] }
    // But for those that it knew to be out: what they wrote since stays out, whatever the storage has of it.
    const counted = [...leaving].map((name) => [name, difference.revoked.get(name) ?? joined(seen.get(name) ?? nothing, read.get(name) ?? nothing)] as const)
    return { seen: new Map(counted), snapshot, inForce }
  }

  /**
   * Makes this browser, `name`, a device of the vault, from which `without`, some of `devices`, lose their place: null when that is done, and its storage is gone on with. Nothing is
   * written here before the storage has the keyring that says so. It is closed once this ends, whatever came of it, and not before, though the user leaves the screen. `along` are those of
   * `without` that nothing was said of, for the next try.
   */
  async join(name: string, without: ReadonlySet<Identifier> = this.leaving, confirmed: Confirmed = new Set(), along: ReadonlySet<Identifier> = new Set()): Promise<JoinIssue | null> {
    if (this.#state !== 'found') throw new Error('joined or closed already')
    this.#state = 'joining'
    const { identifier, storage } = this.found
    let issue: JoinIssue | null = 'notKept'
    try {
      const chosen = { vault: this.found.keyring.vault, shown: new Set(this.devices.map((device) => device.identifier)), leaving: new Set([...without, ...this.outSince]), confirmed, along }
      await noteTry(chosen, this.found.wanted.leaving)
      await noteRefused(this.found.keyring.vault, [...this.returning].filter((device) => !without.has(device)))
      issue = await this.#join(name, without, confirmed)
    } catch (error) {
      if (error instanceof RangeError) throw error
      issue = mayPass(error) ? 'away' : 'notKept'
    } finally {
      if (this.#areOthersOut === 'maybe' && issue === 'away') issue = 'othersMayBeOut'
      else if (this.#areOthersOut === true && issue) issue = issue === 'notKept' ? 'othersOutNotKept' : 'othersOut'
      // Nobody has its token from here on.
      if (issue) await storage.dropDevice(identifier).catch(() => {})
      this.#state = 'closed'
      letGo(this.#held)
    }
    // Whatever comes of the first exchange: the vault is here.
    if (!issue) openKeptStorage().catch(() => {})
    return issue
  }

  async #join(name: string, without: ReadonlySet<Identifier>, confirmed: Confirmed): Promise<JoinIssue | null> {
    const { identifier, keys, deviceToken, words, keyring, storage, own } = this.found
    const leaving = new Set([...without, ...leftIn(keyring, this.found.former)])
    const taken = await this.takeOut(without)
    if (typeof taken === 'string') return taken
    const { seen, snapshot, inForce } = taken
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
      // The storage refuses what follows a keyring that is not in force any more, but the snapshot is not to be taken over for nothing.
      if (!areEqual(sha256((await storage.keyringInForce()).bytes), inForce)) return 'changed'
      if (snapshot) await takeOver(snapshot)
      if (!(await this.#publish(sealed, inForce))) return 'changed'
      await takePlace({ device: identifier, keys, taken: [keyring, next], without: new Set([...without, ...this.outSince]), confirmed, token: deviceToken }, own)
      return null
    } finally {
      next.close()
    }
  }

  /** Whether `next` is in force, in the place of the keyring of hash `seen`. Asked of the storage too when it refuses, or when its answer is lost: the browser may have sent the request twice. */
  async #publish(next: Bytes, seen: Bytes): Promise<boolean> {
    const { recovery, keyring, wordsToken, storage } = this.found
    let failure: unknown = null
    const isTaken = await recovery.swapKeyring(keyring.vault, keyring.version, seen, next, wordsToken).catch((error: unknown) => ((failure = error), false))
    if (isTaken) return true
    const { bytes: last } = await storage.keyringInForce().catch((error: unknown) => Promise.reject(failure ?? error))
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
 * of a device that stays is taken: one that leaves could count what it is still to write. That of one of `out`, which lost its place before it may have made it, is not taken over: the one
 * before is then looked at.
 */
async function leavingEntries(leaving: ReadonlySet<Identifier>, out: ReadonlyMap<Identifier, unknown>, keyring: Keyring, storage: Pick<VaultStorage, 'readSince' | 'snapshots'>): Promise<LeavingEntries> {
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
    const read = (sealed: Bytes) => {
      const header = orNull(() => openSnapshotHeader(sealed, keyring.vault, vaultKeyOf(signedEpoch(sealed)), publicKeyOf))
      return header && !out.has(header.author) ? { sealed, ...header } : null
    }
    let snapshot = latest && read(latest.header)
    if (latest && !snapshot) for (const { header } of (await storage.snapshots()).all) if ((snapshot = read(header))) break
    if (snapshot && leaving.has(snapshot.author)) return { seen, snapshot: sha256(snapshot.sealed) }
    for (const [author, covered] of snapshot?.covered ?? []) if (leaving.has(author)) seen.set(author, covered)
    return { seen, snapshot: null }
  } finally {
    for (const key of keys.values()) key?.close()
  }
}
