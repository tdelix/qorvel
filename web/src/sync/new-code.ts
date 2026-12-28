import { randomBytes, type Bytes } from '../crypto/bytes.ts'
import { signerOf } from '../crypto/ed25519.ts'
import { sha256 } from '../crypto/hash.ts'
import { recoveryIdentifier, type Identifier } from '../crypto/identifier.ts'
import { areEqual, haveSameKeys, type Keyring } from '../crypto/keyring.ts'
import { nextKeyring } from '../crypto/keyring-writer.ts'
import { isOrigin } from '../crypto/origin.ts'
import { readRecoveryWords, recoveryWordCount, recoveryWords, type Reading } from '../crypto/recovery-code.ts'
import { RecoveryKeys } from '../crypto/recovery-keys.ts'
import { Secret } from '../crypto/secret.ts'
import { keptKeyrings, openOwnDevice, takeKeyrings, type OwnDevice } from '../device-store.ts'
import { letInBy, vaultOf } from '../devices/members.ts'
import { noteRemovals, pendingRemovals, removals } from '../removal-store.ts'
import { mayPass } from './ask-until.ts'
import type { Places } from './places.ts'
import { recoveryStorage, type CodeStorage } from './recovery-storage.ts'
import { devicesWithout } from './removal.ts'
import { sendChanges, sending } from './sending.ts'
import { StorageRefusal } from './storage.ts'

/** Why the 24 words cannot give their place to others. */
export type NoNewCode =
  | Exclude<Reading, { kind: 'valid' }>
  /** This browser is of no vault. */
  | { kind: 'noVault' }
  /** It has no place in its vault any more. */
  | { kind: 'out' }
  | { kind: 'otherWords' }
  /** The storage knows them no more: they were changed since. */
  | { kind: 'formerWords' }
  | { kind: 'away' }

type Options = { storage?: CodeStorage }

/**
 * New words for the vault of this browser, to take the place of those in force, `typed` by the user, on the storage at `origin`. Without these there is no way to it, whatever this browser holds.
 * Nothing is changed before `confirm`, and closing it leaves the words as they are.
 */
export async function prepareNewCode(typed: string, origin: string, { storage = recoveryStorage }: Options = {}): Promise<NewCode | NoNewCode> {
  const read = readRecoveryWords(typed)
  if (read.kind !== 'valid') return read
  const former = new RecoveryKeys(read.entropy)
  read.entropy.close()
  let isGiven = false
  try {
    if (!isOrigin(origin)) return { kind: 'formerWords' }
    // What the others changed of the keyring comes first: the words are to sign after that.
    await sendChanges()
    const own = await openOwnDevice()
    if (!own) return { kind: 'noVault' }
    const { keyring } = own
    keyring.close()
    if (sending.value.problem === 'out') return { kind: 'out' }
    if (!haveSameKeys(former.publicKeys(), keyring.body.recovery)) return { kind: 'otherWords' }
    const token = former.storeToken(origin)
    try {
      // Before anything is written on paper for nothing.
      if ((await storage.findVault(token)) !== keyring.vault) return { kind: 'formerWords' }
    } catch (error) {
      if (mayPass(error)) return { kind: 'away' }
      throw error
    } finally {
      token.close()
    }
    const places = await placesOf(own)
    isGiven = true
    return new NewCode({ vault: keyring.vault, former, origin, storage }, keyring.hash, places)
  } finally {
    if (!isGiven) former.close()
  }
}

/** Those of the vault of this browser. One that the user took out from here is in no doubt, but those that it had let in are, until the user answered for them. */
async function placesOf({ identifier: here, keyring }: OwnDevice, chosen: ReadonlySet<Identifier> = new Set()): Promise<Places> {
  const known = keyring.body.devices
  const pending = await pendingRemovals()
  const vault = vaultOf(keyring, here)
  const guests = new Set([...removals.value.takenOut].flatMap(([device, kept]) => letInBy(device, vault).filter(({ identifier }) => !kept.has(identifier)).map(({ identifier }) => identifier)))
  const active = known.filter(({ seen }) => !seen)
  const devices = active.filter(({ identifier }) => identifier !== here && !pending.has(identifier))
  return {
    devices,
    known,
    here: active.find(({ identifier }) => identifier === here) ?? null,
    gone: active.filter(({ identifier }) => pending.has(identifier)),
    guests,
    leaving: new Set(devices.map(({ identifier }) => identifier).filter((name) => guests.has(name) || chosen.has(name))),
    ...{ returning: new Set(), answered: new Set(), isEndUnreadable: false, isUnlikeHeld: false, isBack: false, takenOut: null },
  }
}

/**
 * `changed`: the vault did meanwhile, and nothing was replaced; its devices are to be looked at again, and the new words are still good. `refused`: the words are those of before, and the new
 * ones are worth nothing. `away`: the words are those of before, and the storage does not answer. `unanswered`: nothing tells which are in force, and the same try again does no harm.
 */
export type CodeCheck = 'made' | 'wrong' | 'changed' | 'refused' | 'oldStorage' | 'away' | 'unanswered'
type Changed = Exclude<CodeCheck, 'wrong'>

type Asked = { vault: Identifier; former: RecoveryKeys; origin: string; storage: CodeStorage }

/** The new words and what puts them in force, until it is closed. */
export class NewCode {
  readonly kind = 'ready'
  /** To be written on paper, in their order. */
  readonly words: readonly string[]
  /** Which of them, from 1, are to be typed. */
  asked: readonly number[]
  readonly #asked: Asked
  readonly #next: RecoveryKeys
  /** The hash of the keyring whose devices `places` shows. */
  #known: Bytes
  #places: Places
  /** The keyring that makes the change, the same at each try: the storage may have it. */
  #sealed: Bytes | null = null
  /** Those that the storage was asked to refuse, and that have their place still. */
  #cut: ReadonlySet<Identifier> = new Set()
  #isRunning = false
  #isClosed = false

  constructor(asked: Asked, known: Bytes, places: Places) {
    this.#asked = asked
    this.#known = known
    this.#places = places
    const entropy = new Secret(randomBytes(32))
    this.words = recoveryWords(entropy)
    this.#next = new RecoveryKeys(entropy)
    entropy.close()
    this.asked = drawPlaces()
  }

  /** The devices of the vault, to be shown before `confirm`: whoever keeps its place gets the new vault key. */
  get places(): Places {
    return this.#places
  }

  /** Whether the storage was given the change: the new words may be in force, whatever it answered. */
  get isSent(): boolean {
    return this.#sealed !== null
  }

  /**
   * Puts the words in force once `typed`, in the order of `asked`, shows that they are on paper; otherwise asks for others. `without`, some of the devices of `places`, lose their place by the
   * same signature. Once it is sent, that is what it stays.
   */
  async confirm(typed: readonly string[], without: ReadonlySet<Identifier>): Promise<CodeCheck> {
    if (this.#isClosed || this.#isRunning) throw new Error('closed, or under way already')
    if (!this.asked.every((place, index) => typed[index]?.trim().toLowerCase() === this.words[place - 1])) {
      this.asked = drawPlaces()
      return 'wrong'
    }
    const names = new Set(this.#places.devices.map(({ identifier }) => identifier))
    if ([...without].some((name) => !names.has(name))) throw new RangeError('not a device that was shown')
    this.#isRunning = true
    try {
      const check = await this.#change(new Set([...without, ...this.#places.gone.map(({ identifier }) => identifier)]))
      if (check === 'made') this.#cut = new Set()
      // Whoever changes the vault key tells what comes next under it.
      if (check === 'made') void sendChanges()
      return check
    } finally {
      this.#isRunning = false
      if (this.#isClosed) this.#wipe()
    }
  }

  /** The storage takes the change before this browser does, for it is the one that finds the vault from the words: whatever stops the page between the two, the next exchange takes it from there. */
  async #change(leaving: ReadonlySet<Identifier>): Promise<Changed> {
    const issue = this.#sealed ? null : await this.#cutOff(leaving)
    if (issue) return issue
    const own = await this.#open()
    if (!own) return 'refused'
    const held = own.keyring
    try {
      // It came back from the storage since.
      if (this.#sealed && (await keptKeyrings()).some(({ bytes }) => areEqual(bytes, this.#sealed!))) return 'made'
      if (!areEqual(held.hash, this.#known)) return await this.#lookAgain(leaving)
      this.#sealed ??= await this.#seal(own, leaving)
      // Read as any device will.
      const next = (await held.openNext(this.#sealed, own.reader))!
      try {
        const answer = await this.#store(held, this.#sealed)
        if (answer === 'made') await keepNext(own, next)
        return answer === 'refused' ? await this.#lookAgain(leaving) : answer
      } finally {
        next.close()
      }
    } finally {
      held.close()
    }
  }

  /** What this browser is in the vault that the words are changed of, null when it is of none, or of another one. */
  async #open(): Promise<OwnDevice | null> {
    const own = await openOwnDevice()
    if (own?.keyring.vault === this.#asked.vault) return own
    own?.keyring.close()
    return null
  }

  /**
   * Has the storage refuse everyone but those that keep their place, all at once, those that no keyring names included: whoever saw the former words may have let some in. What `leaving`
   * wrote is then read to its end. Null when that is done.
   */
  async #cutOff(leaving: ReadonlySet<Identifier>): Promise<Changed | null> {
    const own = await this.#open()
    if (!own) return 'refused'
    const { keyring } = own
    keyring.close()
    if (!areEqual(keyring.hash, this.#known)) return this.#lookAgain(leaving)
    const { former, origin, storage } = this.#asked
    const token = former.storeToken(origin)
    const staying = keyring.body.devices.filter(({ identifier, seen }) => !seen && !leaving.has(identifier)).map(({ identifier }) => identifier)
    try {
      const inForce = await storage.keepOnly(keyring.vault, staying, keyring, null, token)
      if (inForce === 'oldStorage') return inForce
      if (inForce === 'changed') return await this.#lookAgain(leaving)
      this.#cut = leaving
      if (!areEqual(inForce, keyring.hash)) return await this.#lookAgain(leaving)
    } catch (error) {
      if (!mayPass(error)) {
        if (error instanceof StorageRefusal && [401, 403].includes(error.status)) return 'refused'
        throw error
      }
      // It may have done so.
      this.#cut = leaving
      return 'away'
    } finally {
      token.close()
    }
    if (leaving.size === 0) return null
    await sendChanges()
    const { problem } = sending.value
    if (problem === 'failed') throw new Error('the journal was not read')
    return problem === 'away' ? 'away' : problem === 'out' ? 'refused' : null
  }

  /**
   * Another keyring came first, and what was signed on the one before is void, once the storage says that it did not take it. Those that it refuses already lose their place by the hand of
   * this browser: the user wanted that whatever becomes of the words.
   */
  async #lookAgain(leaving: ReadonlySet<Identifier>): Promise<Changed> {
    const { former, origin, storage, vault } = this.#asked
    const [token, newToken] = [former.storeToken(origin), this.#next.storeToken(origin)]
    try {
      if (this.#sealed) {
        try {
          if ((await storage.findVault(newToken)) === vault) return 'made'
        } catch {
          return 'unanswered'
        }
        this.#sealed = null
      }
      await this.#finishCut()
      await sendChanges()
      const own = await this.#open()
      if (!own || sending.value.problem === 'out') {
        own?.keyring.close()
        return 'refused'
      }
      const { keyring } = own
      keyring.close()
      if (!haveSameKeys(former.publicKeys(), keyring.body.recovery) || (await storage.findVault(token)) !== vault) return 'refused'
      // What the storage has is not to be followed, or not now: it would be the same again.
      if (areEqual(keyring.hash, this.#known)) return sending.value.problem === 'away' ? 'away' : 'refused'
      this.#known = keyring.hash
      this.#places = await placesOf(own, leaving)
      return 'changed'
    } catch (error) {
      if (mayPass(error)) return 'away'
      throw error
    } finally {
      token.close()
      newToken.close()
    }
  }

  /** Has those that the storage was asked to refuse lose their place all the same, by an exchange that follows. */
  async #finishCut(): Promise<void> {
    if (this.#cut.size === 0) return
    await noteRemovals(this.#asked.vault, this.#cut)
    this.#cut = new Set()
  }

  async #seal(own: OwnDevice, leaving: ReadonlySet<Identifier>): Promise<Bytes> {
    const devices = await devicesWithout(own, own.keyring, leaving)
    const { publicKey, privateKey } = this.#asked.former.signingPair()
    try {
      return await nextKeyring(own.keyring, { ...signerOf(privateKey), identifier: recoveryIdentifier, publicKey }, devices, { newWords: this.#next })
    } finally {
      privateKey.close()
    }
  }

  async #store({ vault, version }: Keyring, sealed: Bytes): Promise<'made' | 'refused' | 'unanswered'> {
    const { former, origin, storage } = this.#asked
    const [token, newToken] = [former.storeToken(origin), this.#next.storeToken(origin)]
    try {
      let failure: unknown = null
      const isTaken = await storage.changeCode(vault, version, sealed, token, newToken.read((bytes) => sha256(bytes))).catch((error: unknown) => ((failure = error), false))
      if (isTaken) return 'made'
      // It may have taken it by a former try whose answer was lost, or by this one.
      try {
        if ((await storage.findVault(newToken)) === vault) return 'made'
      } catch {
        return 'unanswered'
      }
      return failure !== null && mayPass(failure) ? 'unanswered' : 'refused'
    } finally {
      token.close()
      newToken.close()
    }
  }

  /** What is under way goes to its end first. */
  close(): void {
    if (this.#isClosed) return
    this.#isClosed = true
    if (!this.#isRunning) this.#wipe()
  }

  #wipe(): void {
    if (this.#cut.size > 0)
      this.#finishCut()
        .then(sendChanges)
        .catch((error: unknown) => console.warn('Devices that the storage refuses are still to be taken out', error instanceof Error ? error.name : error))
    this.#asked.former.close()
    this.#next.close()
  }
}

/** The new words are in force whatever comes of it: when this browser does not keep them, the next exchange brings them. */
async function keepNext({ keyring }: OwnDevice, next: Keyring): Promise<void> {
  try {
    await takeKeyrings(keyring, [next])
  } catch (error) {
    console.warn('The new keyring was not kept yet', error instanceof Error ? error.name : error)
  }
}

const askedCount = 3

/** Three places, in their order, that nobody can tell. */
function drawPlaces(): number[] {
  const places = new Set<number>()
  // 240 is a multiple of 24: each is as likely as the others.
  while (places.size < askedCount) for (const byte of randomBytes(8)) if (byte < 240 && places.size < askedCount) places.add((byte % recoveryWordCount) + 1)
  return [...places].sort((one, other) => one - other)
}
