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
import { isConfirmed, withoutGuests, type Confirmed } from '../devices/confirmed.ts'
import { letInBy, vaultOf } from '../devices/members.ts'
import { owedTo } from '../pair/answers.ts'
import { askToRefuse } from '../refused-store.ts'
import { noteCut, pendingRemovals, removals, settleCut, takeUpCut } from '../removal-store.ts'
import { mayPass } from './ask-until.ts'
import { holdCut } from './cut-off.ts'
import type { Places } from './places.ts'
import { recoveryStorage, type CodeStorage } from './recovery-storage.ts'
import { devicesWithout } from './removal.ts'
import { askAgain, sendChanges, sending } from './sending.ts'
import { pace } from './storage-pace.ts'
import { ForeignAnswer, StorageRefusal } from './storage.ts'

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
  /** What the storage has of the devices cannot be checked, and would be no better later. */
  | { kind: 'unchecked' }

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
    await askAgain()
    const own = await openOwnDevice()
    if (!own) return { kind: 'noVault' }
    const { keyring } = own
    keyring.close()
    const { isOpen, problem } = sending.value
    if (problem === 'out') return { kind: 'out' }
    if (!haveSameKeys(former.publicKeys(), keyring.body.recovery)) return { kind: 'otherWords' }
    // They may have changed since, and so may the words: whatever else stopped the exchange comes after that.
    if (!isOpen || problem === 'away') return { kind: 'away' }
    if (problem === 'failed') return { kind: 'unchecked' }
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

const takenOutNow = (): ReadonlySet<Identifier> => new Set(removals.value.takenOut.keys())

/** Those of the vault of this browser. One that the user took out from here is in no doubt, but those that it had let in are, until the user answered for them. */
async function placesOf({ identifier: here, keyring }: OwnDevice, chosen: ReadonlySet<Identifier> = new Set(), confirmed: Confirmed = new Set()): Promise<Places> {
  const known = keyring.body.devices
  const pending = await pendingRemovals()
  const vault = vaultOf(keyring, here)
  const guests = new Set([...removals.value.takenOut].flatMap(([device, kept]) => letInBy(device, vault, here).filter(({ identifier }) => !kept.has(identifier)).map(({ identifier }) => identifier)))
  const { takenOut, refused } = removals.value
  const keptBefore = new Set([...takenOut.values()].flatMap((kept) => [...kept]))
  const active = known.filter(({ seen }) => !seen)
  const devices = active.filter(({ identifier }) => identifier !== here && !pending.has(identifier))
  // One that came since by one of `chosen` is as the others that this one let in.
  const along = owedTo({ known, own: here }, chosen)
  const isDoubtful = (name: Identifier) => (guests.has(name) || (along.has(name) && !keptBefore.has(name))) && !isConfirmed(confirmed, name, 'guest')
  return {
    devices,
    known,
    own: here,
    confirmed,
    here: active.find(({ identifier }) => identifier === here) ?? null,
    gone: active.filter(({ identifier }) => pending.has(identifier)),
    guests,
    refused,
    leaving: new Set(devices.map(({ identifier }) => identifier).filter((name) => chosen.has(name) || isDoubtful(name))),
    said: new Set(devices.map(({ identifier }) => identifier).filter((name) => chosen.has(name))),
    // Those that were taken out from here are in `guests` by what they let in.
    outSince: new Set(known.filter(({ identifier, seen }) => seen && chosen.has(identifier) && !takenOut.has(identifier)).map(({ identifier }) => identifier)),
    ...{ along: new Set(), returning: new Set(), answered: new Set(), isEndUnreadable: false, isUnlikeHeld: false, isBack: false, takenOut: null },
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
  /** Those that were taken out from here as the devices were last shown: a yes about a guest is about these too. */
  #about: ReadonlySet<Identifier> = takenOutNow()
  /** The keyring that makes the change, the same at each try: the storage may have it. */
  #sealed: Bytes | null = null
  /** Those that the storage was asked to refuse, and that have their place still. They are on the disk as well, for this page may end. */
  #cut: ReadonlySet<Identifier> = new Set()
  #isCutOff = false
  /** Those that the user asked to take out, of which the storage heard nothing: on the disk as well, and still for the user to keep after all. */
  #noted: ReadonlySet<Identifier> = new Set()
  /** Those of them that the user keeps after all, until the disk has it so. */
  #keptAfterAll: ReadonlySet<Identifier> = new Set()
  /** What `follow` has under way: it never fails. */
  #following: Promise<void> = Promise.resolve()
  /** Those that the user said to keep. */
  #confirmed: Confirmed = new Set()
  /** Has the other tabs leave them to this one. */
  #hold: Promise<() => void> | null = null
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

  /** Whether it may refuse those that lost their place, of the devices that `places` shows: they do, whatever becomes of the words. */
  get isCutOff(): boolean {
    return this.#isCutOff
  }

  /** Those that the storage heard nothing of, and that lose their place once it answers if the user leaves it at that. */
  get noted(): ReadonlySet<Identifier> {
    return this.#noted
  }

  /** What the user says of the devices while some are noted: those that keep their place after all are so no more. The others that are to lose theirs are noted once asked for. */
  async follow({ without, confirmed }: { without: ReadonlySet<Identifier>; confirmed: Confirmed }): Promise<void> {
    if (this.#noted.size === 0 || this.#isClosed || this.#isRunning) return
    this.#keptAfterAll = new Set([...this.#noted].filter((name) => !without.has(name)))
    const written = this.#following.then(() => this.#dropKept(confirmed))
    this.#following = written.catch(() => {})
    await written
  }

  /** They are out of `#noted` once the disk has it so: what comes next puts right one that failed. */
  async #dropKept(confirmed: Confirmed): Promise<void> {
    const devices = new Set([...this.#noted].filter((name) => !this.#keptAfterAll.has(name)))
    if (devices.size === this.#noted.size) return
    await noteCut(this.#asked.vault, { devices, confirmed, about: this.#about }, this.#noted)
    this.#noted = devices
  }

  /** Whether the storage was given the change: the new words may be in force, whatever it answered. */
  get isSent(): boolean {
    return this.#sealed !== null
  }

  /**
   * Puts the words in force once `typed`, in the order of `asked`, shows that they are on paper; otherwise asks for others. `without`, some of the devices of `places`, lose their place by the
   * same signature. Once it is sent, that is what it stays. `confirmed` are those that the user said to keep, whoever let them in: nobody asks about them again.
   */
  async confirm(typed: readonly string[], without: ReadonlySet<Identifier>, confirmed: Confirmed = new Set()): Promise<CodeCheck> {
    if (this.#isClosed || this.#isRunning) throw new Error('closed, or under way already')
    if (!this.asked.every((place, index) => typed[index]?.trim().toLowerCase() === this.words[place - 1])) {
      this.asked = drawPlaces()
      return 'wrong'
    }
    const names = new Set(this.#places.devices.map(({ identifier }) => identifier))
    if ([...without].some((name) => !names.has(name))) throw new RangeError('not a device that was shown')
    this.#isRunning = true
    this.#confirmed = confirmed
    try {
      await this.#following
      const check = await this.#change(new Set([...without, ...this.#places.gone.map(({ identifier }) => identifier)]))
      if (check === 'away' && !this.#isCutOff) await this.#note(without)
      if (check === 'made') await this.#settle(new Set([...without, ...this.#places.outSince]))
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
    const gone = new Set(this.#places.gone.map(({ identifier }) => identifier))
    // The others are to leave already.
    const asked = new Set([...leaving].filter((name) => !gone.has(name)))
    // The user was told of these: whatever the storage says to this try, they stay noted.
    const before = this.#noted
    await this.#note(asked)
    const { former, origin, storage } = this.#asked
    const token = former.storeToken(origin)
    const staying = keyring.body.devices.filter(({ identifier, seen }) => !seen && !leaving.has(identifier)).map(({ identifier }) => identifier)
    let inForce: Awaited<ReturnType<CodeStorage['keepOnly']>>
    try {
      inForce = await askToRefuse(keyring.vault, leaving, () => storage.keepOnly(keyring.vault, staying, keyring, null, token), (answer) => typeof answer !== 'string')
    } catch (error) {
      if (error instanceof StorageRefusal && error.status >= 400 && !mayPass(error)) {
        await this.#forgetNoted(before)
        if ([401, 403].includes(error.status)) return 'refused'
        throw error
      }
      // The storage heard of nothing: they stay noted.
      if (error instanceof ForeignAnswer) return 'away'
      // It may have done so.
      this.#setCut(asked)
      if (mayPass(error)) return 'away'
      throw error
    } finally {
      token.close()
    }
    if (inForce === 'oldStorage' || inForce === 'changed') {
      await this.#forgetNoted(before)
      return inForce === 'changed' ? this.#lookAgain(leaving) : inForce
    }
    this.#setCut(asked)
    if (!areEqual(inForce, keyring.hash)) return this.#lookAgain(leaving)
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
      await pendingRemovals()
      const about = takenOutNow()
      // Another tab took one out meanwhile: nothing was said of those that it had let in.
      if ([...about].some((device) => !this.#about.has(device) && !leaving.has(device))) this.#confirmed = withoutGuests(this.#confirmed)
      this.#about = about
      this.#places = await placesOf(own, new Set([...leaving, ...this.#places.outSince]), this.#confirmed)
      this.#isCutOff = false
      return 'changed'
    } catch (error) {
      if (mayPass(error)) return 'away'
      throw error
    } finally {
      token.close()
      newToken.close()
    }
  }

  /** Has those that the storage was asked to refuse, or `noted`, lose their place all the same, by an exchange that follows. */
  async #finishCut(noted: ReadonlySet<Identifier> = new Set()): Promise<void> {
    if (this.#cut.size + noted.size === 0) return
    await takeUpCut(new Set([...this.#cut, ...noted]))
    this.#cut = new Set()
  }

  #setCut(devices: ReadonlySet<Identifier>): void {
    this.#cut = devices
    this.#isCutOff = devices.size > 0
    this.#noted = new Set()
  }

  /** Notes `devices` in the place of those that were. */
  async #note(devices: ReadonlySet<Identifier>): Promise<void> {
    if (devices.size === 0 && this.#noted.size === 0) return
    await (this.#hold ??= holdCut())
    await noteCut(this.#asked.vault, { devices, confirmed: this.#confirmed, about: this.#about }, this.#noted)
    this.#noted = devices
    this.#keptAfterAll = new Set()
  }

  /** None of those that are noted is refused by the storage, but for the ones that it may have refused by a request before. `staying` are noted still. */
  async #forgetNoted(staying: ReadonlySet<Identifier>): Promise<void> {
    const devices = new Set([...this.#noted].filter((name) => !staying.has(name) && !this.#cut.has(name)))
    if (devices.size > 0) await settleCut({ devices, confirmed: new Set(), about: new Set() }, false)
    this.#noted = new Set([...this.#noted].filter((name) => staying.has(name)))
  }

  /** `devices` have no place any more: the user is to be asked about those that they had let in. When that is not kept, the next opening of the site does so. */
  async #settle(devices: ReadonlySet<Identifier>): Promise<void> {
    this.#cut = this.#noted = new Set()
    if (devices.size === 0 && this.#confirmed.size === 0) return
    await settleCut({ devices, confirmed: this.#confirmed, about: this.#about }, true).catch((error: unknown) => console.warn('The devices that lost their place were not noted', error instanceof Error ? error.name : error))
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

  /** Has those that are to lose their place do so by the next exchange, now. */
  async #leave(): Promise<void> {
    // Nobody waits here for the storage to be worth asking again, as when a device is taken out. At once, for the page may be about to end.
    if (this.#cut.size > 0 || [...this.#noted].some((name) => !this.#keptAfterAll.has(name))) pace.askAgain()
    await this.#following
    // Whoever is kept after all does not leave, though the disk fails once more.
    await this.#dropKept(this.#confirmed).catch((error: unknown) => console.warn('What was said of the devices was not kept', error instanceof Error ? error.name : error))
    const noted = new Set([...this.#noted].filter((name) => !this.#keptAfterAll.has(name)))
    if (this.#cut.size + noted.size === 0) return
    await this.#finishCut(noted)
    await sendChanges()
  }

  #wipe(): void {
    this.#leave()
      .catch((error: unknown) => console.warn('Devices that the storage refuses are still to be taken out', error instanceof Error ? error.name : error))
      .finally(() => void this.#hold?.then((release) => release()))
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
