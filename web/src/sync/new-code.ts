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
import { mayPass } from './ask-until.ts'
import { recoveryStorage, type CodeStorage } from './recovery-storage.ts'
import { askAgain, sendChanges, sending } from './sending.ts'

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
    await askAgain()
    const own = await openOwnDevice()
    if (!own) return { kind: 'noVault' }
    const { keyring } = own
    keyring.close()
    const { isOpen, problem } = sending.value
    if (problem === 'out') return { kind: 'out' }
    if (!haveSameKeys(former.publicKeys(), keyring.body.recovery)) return { kind: 'otherWords' }
    // They may have changed since, and so may the words: whatever else stopped the exchange comes after that.
    if (!isOpen || problem === 'away' || problem === 'failed') return { kind: 'away' }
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
    isGiven = true
    return new NewCode({ vault: keyring.vault, known: keyring.hash, former, origin, storage })
  } finally {
    if (!isGiven) former.close()
  }
}

/** `refused`: the words are those of before, whatever changed the vault meanwhile. `unanswered`: nothing tells which are in force, and the same try again does no harm. */
export type CodeCheck = 'made' | 'wrong' | 'refused' | 'unanswered'

type Asked = { vault: Identifier; known: Bytes; former: RecoveryKeys; origin: string; storage: CodeStorage }

/** The new words and what puts them in force, until it is closed. */
export class NewCode {
  readonly kind = 'ready'
  /** To be written on paper, in their order. */
  readonly words: readonly string[]
  /** Which of them, from 1, are to be typed. */
  asked: readonly number[]
  readonly #asked: Asked
  readonly #next: RecoveryKeys
  /** The keyring that makes the change, the same at each try: the storage may have it. */
  #sealed: Bytes | null = null
  #isRunning = false
  #isClosed = false

  constructor(asked: Asked) {
    this.#asked = asked
    const entropy = new Secret(randomBytes(32))
    this.words = recoveryWords(entropy)
    this.#next = new RecoveryKeys(entropy)
    entropy.close()
    this.asked = drawPlaces()
  }

  /** Puts the words in force once `typed`, in the order of `asked`, shows that they are on paper; otherwise asks for others. */
  async confirm(typed: readonly string[]): Promise<CodeCheck> {
    if (this.#isClosed || this.#isRunning) throw new Error('closed, or under way already')
    if (!this.asked.every((place, index) => typed[index]?.trim().toLowerCase() === this.words[place - 1])) {
      this.asked = drawPlaces()
      return 'wrong'
    }
    this.#isRunning = true
    try {
      const check = await this.#change()
      // Whoever changes the vault key tells what comes next under it.
      if (check === 'made') void sendChanges()
      return check
    } finally {
      this.#isRunning = false
      if (this.#isClosed) this.#wipe()
    }
  }

  /** The storage takes the change before this browser does, for it is the one that finds the vault from the words: whatever stops the page between the two, the next exchange takes it from there. */
  async #change(): Promise<CodeCheck> {
    const { vault, known } = this.#asked
    const own = await openOwnDevice()
    if (!own || own.keyring.vault !== vault) {
      own?.keyring.close()
      return 'refused'
    }
    const held = own.keyring
    try {
      // It came back from the storage since.
      if (this.#sealed && (await keptKeyrings()).some(({ bytes }) => areEqual(bytes, this.#sealed!))) return 'made'
      if (!areEqual(held.hash, known)) return 'refused'
      this.#sealed ??= await this.#seal(held)
      // Read as any device will.
      const next = (await held.openNext(this.#sealed, own.reader))!
      try {
        const answer = await this.#store(held, this.#sealed)
        if (answer === 'made') await keepNext(own, next)
        return answer
      } finally {
        next.close()
      }
    } finally {
      held.close()
    }
  }

  async #seal(held: Keyring): Promise<Bytes> {
    const { publicKey, privateKey } = this.#asked.former.signingPair()
    try {
      return await nextKeyring(held, { ...signerOf(privateKey), identifier: recoveryIdentifier, publicKey }, held.body.devices, { newWords: this.#next })
    } finally {
      privateKey.close()
    }
  }

  async #store({ vault, version }: Keyring, sealed: Bytes): Promise<Exclude<CodeCheck, 'wrong'>> {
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
