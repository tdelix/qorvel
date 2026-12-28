import { aeadOpen, nonceBytes, tagBytes } from './aead.ts'
import { ascii, concat, hex, readU16, readU32, type Bytes } from './bytes.ts'
import { ed25519Verify, signatureBytes } from './ed25519.ts'
import { envelopeBytes, openEnvelope } from './envelope.ts'
import { sha256 } from './hash.ts'
import { identifierOf, recoveryIdentifier, type Identifier } from './identifier.ts'
import { mostDevicesByDevice, readKeyringBody, recipientsOf, type KeyringBody, type KeyringDevice, type RecoveryPublicKeys } from './keyring-body.ts'
import { entryTiers, unpad } from './padding.ts'
import type { PairingKeys } from './pairing.ts'
import type { RecoveryKeys } from './recovery-keys.ts'
import { RefusedBytes, type Check } from './refused.ts'
import { Secret } from './secret.ts'
import { unwrapVaultKey } from './wrapped-key.ts'
import { recipientOf, type Recipient } from './x25519.ts'

const formatVersion = 1
const vaultAt = 1
const versionAt = 17
const epochAt = 21
const hashAt = 25
const countAt = 57
const envelopesAt = 59
const recipientBytes = 16 + envelopeBytes

/** Who opens a keyring: a device, or the 24 words under `recoveryIdentifier`. */
export type KeyringReader = { identifier: Identifier; recipient: Recipient }

/** What a device keeps of a keyring that it accepted: as sealed as it came, and the hash by which it is known again. */
export type KeptKeyring = Pick<Keyring, 'version' | 'bytes' | 'hash'>

/** What an envelope and the private part give before anything vouches for them. */
type Inside = { body: KeyringBody; vaultKey: Secret }

/**
 * The keyring of a vault, checked: its devices, the public keys of the 24 words, and the vault keys, wiped by `close`.
 *
 * There is no way to one but `openNext`, `openWithWords`, `openFromBackup`, `openFromHost` and `reopen`. Whoever keeps one keeps its bytes and its hash too, never its key.
 */
export class Keyring {
  readonly bytes: Bytes
  readonly hash: Bytes
  /** That of the keyring it comes after, all zero for the first one. */
  readonly previousHash: Bytes
  readonly vault: Identifier
  readonly version: number
  readonly epoch: number
  readonly body: KeyringBody
  readonly vaultKey: Secret

  private constructor(sealed: SealedKeyring, { body, vaultKey }: Inside) {
    this.bytes = sealed.bytes
    this.hash = sha256(sealed.bytes)
    this.previousHash = sealed.previousHash
    this.vault = sealed.vault
    this.version = sealed.version
    this.epoch = sealed.epoch
    this.body = body
    this.vaultKey = vaultKey
  }

  /** The vault key of `epoch`, this one or an earlier one, which the caller closes; null for one that is not known yet. */
  vaultKeyOf(epoch: number): Secret | null {
    if (!Number.isInteger(epoch) || epoch < 1 || epoch > this.epoch) return null
    return openOldKeys(this.body.oldKeys.slice(0, this.epoch - epoch), this.vaultKey, this)
  }

  /** The key that proves what `author` signs, null for whoever has no right to write: an unknown device or a revoked one. */
  signingKeyOf(author: Identifier): Bytes | null {
    return this.body.devices.find(({ identifier, seen }) => identifier === author && !seen)?.signingKey ?? null
  }

  /**
   * Reads the keyring that comes after this one, null when `bytes` are this one again. Everything is checked against what this one says:
   * who may sign, what may change. An older one, another one of this version or one that does not follow is refused.
   */
  async openNext(bytes: Uint8Array, reader: KeyringReader): Promise<Keyring | null> {
    const next = new SealedKeyring(bytes)
    next.checkVault(this.vault)
    if (next.version < this.version) refuse('rollback')
    if (next.version === this.version) return areEqual(next.bytes, this.bytes) ? null : refuse('fork')
    if (next.version > this.version + 1) refuse('gap')
    if (!areEqual(next.previousHash, this.hash)) refuse('chain')
    if (next.epoch !== this.epoch && next.epoch !== this.epoch + 1) refuse('epoch')
    return Keyring.#opened(next, reader, (inside) => {
      checkSignatures(next, inside.body, this)
      checkFollows(inside.body, this.body, next.epoch === this.epoch)
      checkVaultKeys(next, inside, this)
    })
  }

  close(): void {
    this.vaultKey.close()
  }

  /**
   * Where a device that holds nothing yet starts from: a keyring that `words` signed, the first one or one of theirs since. What comes
   * after it is read by `openNext`. Any device knows the public keys of the words and could make a later one to deceive: only a signature
   * of the words counts here.
   */
  static openWithWords(bytes: Uint8Array, vault: Identifier, words: RecoveryKeys): Promise<Keyring> {
    return Keyring.#openedByWords(bytes, vault, words, (sealed, { signer }, signingKey) => {
      if (signer !== recoveryIdentifier) refuse('author')
      sealed.checkFromWords(signingKey)
    })
  }

  /**
   * The keyring that a backup carries, opened with the `words` it was made for. Nothing before it vouches for it: when a device signed it,
   * that device was of the vault at some time, and nothing says that it still is.
   */
  static openFromBackup(bytes: Uint8Array, vault: Identifier, words: RecoveryKeys): Promise<Keyring> {
    return Keyring.#openedByWords(bytes, vault, words, (sealed, body, signingKey) => {
      if (body.signer === recoveryIdentifier) sealed.checkFromWords(signingKey)
      else sealed.checkFromDevice(body)
    })
  }

  /**
   * Where a device let in by `host` starts from: a keyring that `host` signed, where both have their place under the keys that they showed one another. Nothing
   * before it vouches for it. `author` when another one signed it, which is no fault: that of `host` came before.
   */
  static async openFromHost(bytes: Uint8Array, vault: Identifier, host: PairingKeys, guest: PairingKeys, reader: KeyringReader): Promise<Keyring> {
    const sealed = new SealedKeyring(bytes)
    sealed.checkVault(vault)
    return Keyring.#opened(sealed, reader, ({ body, vaultKey }) => {
      if (body.signer !== host.identifier) refuse('author')
      const isAsShown = (shown: PairingKeys) => body.devices.some((device) => !device.seen && device.identifier === shown.identifier && haveSameKeys(device, shown))
      if (!isAsShown(host) || !isAsShown(guest)) refuse('content')
      sealed.checkFromDevice(body)
      openOldKeys(body.oldKeys, vaultKey, sealed).close()
    })
  }

  /** Opens the keyring of these `words`, of which `checkSigner` is given the public key that signs. */
  static async #openedByWords(
    bytes: Uint8Array,
    vault: Identifier,
    words: RecoveryKeys,
    checkSigner: (sealed: SealedKeyring, body: KeyringBody, signingKey: Bytes) => void,
  ): Promise<Keyring> {
    const sealed = new SealedKeyring(bytes)
    sealed.checkVault(vault)
    const [sealing, signing] = [words.sealingPair(), words.signingPair()]
    try {
      const reader = { identifier: recoveryIdentifier, recipient: recipientOf(sealing.privateKey) }
      return await Keyring.#opened(sealed, reader, ({ body, vaultKey }) => {
        const own = { sealingKey: sealing.publicKey, signingKey: signing.publicKey }
        if (!haveSameKeys(body.recovery, own)) refuse('author')
        checkSigner(sealed, body, own.signingKey)
        if (sealed.version === 1 && (sealed.epoch !== 1 || body.devices.some(({ seen, addedBy }) => seen || addedBy !== recoveryIdentifier))) refuse('content')
        openOldKeys(body.oldKeys, vaultKey, sealed).close()
      })
    } finally {
      sealing.privateKey.close()
      signing.privateKey.close()
    }
  }

  /** Reads again the keyring this device had accepted and whose `hash` it kept. */
  static async reopen(bytes: Uint8Array, hash: Uint8Array, vault: Identifier, reader: KeyringReader): Promise<Keyring> {
    if (!areEqual(sha256(bytes), hash)) refuse('hash')
    const sealed = new SealedKeyring(bytes)
    sealed.checkVault(vault)
    return Keyring.#opened(sealed, reader, () => {})
  }

  /** Opens `sealed` and gives it to `check`: no keyring comes out, and no vault key stays, unless it says nothing. */
  static async #opened(sealed: SealedKeyring, reader: KeyringReader, check: (inside: Inside) => void): Promise<Keyring> {
    const inside = await sealed.open(reader)
    try {
      check(inside)
      return new Keyring(sealed, inside)
    } catch (error) {
      inside.vaultKey.close()
      throw error
    }
  }
}

/** Whether `keyring` says by its first byte, which a storage of today takes in one value alone, that a later version of the app wrote it. */
export const isOfLaterFormat = (keyring: Uint8Array): boolean => keyring.length > 0 && keyring[0]! > formatVersion

/** What a keyring shows to the storage, well formed but not proved. */
export class SealedKeyring {
  readonly bytes: Bytes
  readonly vault: Identifier
  readonly version: number
  readonly epoch: number
  readonly previousHash: Bytes
  readonly isSignedTwice: boolean
  /** Those it is sealed to, the 24 words included. */
  readonly recipients: Identifier[]
  readonly #insideAt: number
  readonly #signatureAt: number

  constructor(given: Uint8Array) {
    const bytes = new Uint8Array(given)
    if (bytes.length === 0) refuse('length')
    if (bytes[0] !== formatVersion) refuse('version')
    if (bytes.length < envelopesAt) refuse('length')
    const count = readU16(bytes, countAt)
    this.#insideAt = envelopesAt + count * recipientBytes + nonceBytes + 4
    if (count === 0 || bytes.length < this.#insideAt) refuse('length')
    const insideSize = readU32(bytes, this.#insideAt - 4)
    this.#signatureAt = this.#insideAt + insideSize
    const signaturesSize = bytes.length - this.#signatureAt
    if (signaturesSize !== signatureBytes && signaturesSize !== 2 * signatureBytes) refuse('length')
    if (!entryTiers.includes(insideSize - tagBytes)) refuse('length')

    this.bytes = bytes
    this.isSignedTwice = signaturesSize !== signatureBytes
    this.vault = identifierOf(bytes.subarray(vaultAt, versionAt))
    this.version = readU32(bytes, versionAt)
    this.epoch = readU32(bytes, epochAt)
    this.previousHash = bytes.slice(hashAt, countAt)
    this.recipients = Array.from({ length: count }, (_, index) => identifierOf(bytes.subarray(this.#recipientAt(index), this.#recipientAt(index) + 16)))
    if (this.recipients.some((_, index) => this.#envelope(index)[0] !== formatVersion)) refuse('version')
    const isInOrder = this.recipients.every((recipient, index) => index === 0 || this.recipients[index - 1]! < recipient)
    const isFirst = this.previousHash.every((byte) => byte === 0)
    if (!isInOrder || this.version === 0 || this.epoch === 0 || isFirst !== (this.version === 1)) refuse('content')
  }

  checkVault(expected: Identifier): void {
    if (this.vault !== expected) refuse('vault')
  }

  async open({ identifier, recipient }: KeyringReader): Promise<Inside> {
    const index = this.recipients.indexOf(identifier)
    if (index < 0) refuse('recipients')
    const { vault, epoch } = this
    const purpose = identifier === recoveryIdentifier ? ({ use: 'vaultKeyToRecovery', vault, epoch } as const) : ({ use: 'vaultKeyToDevice', vault, epoch, device: identifier } as const)
    const vaultKey = await openEnvelope(this.#envelope(index), recipient, purpose)
    try {
      const nonce = this.bytes.slice(this.#insideAt - 4 - nonceBytes, this.#insideAt - 4)
      const ad = concat(ascii('qorvel/v1/inside-keyring'), this.bytes.subarray(0, countAt))
      const body = readKeyringBody(unpad(aeadOpen(vaultKey, nonce, ad, this.bytes.subarray(this.#insideAt, this.#signatureAt)), entryTiers), epoch)
      const listed = recipientsOf(body)
      if (listed.size !== this.recipients.length || !this.recipients.every((name) => listed.has(name))) refuse('recipients')
      return { body, vaultKey }
    } catch (error) {
      vaultKey.close()
      throw error
    }
  }

  /** Signed by the words of `key`: alone, or on top of the earlier words that these replaced. Nothing replaces any in version 1. */
  checkFromWords(key: Uint8Array): void {
    const isSigned = this.isSignedTwice ? this.version > 1 && this.isSignedAgainBy(key) : this.isSignedBy(key)
    if (!isSigned) refuse('signature')
  }

  /** Signed by the device that `body` names, under the key that `body` gives for it. The first keyring is never one of these. */
  checkFromDevice({ signer, devices }: KeyringBody): void {
    const device = devices.find(({ identifier, seen }) => identifier === signer && !seen)
    if (!device || this.version === 1) refuse('author')
    if (this.isSignedTwice || !this.isSignedBy(device.signingKey)) refuse('signature')
  }

  /** Who signed it, among those whom `previous` lets change it: what can be told of a keyring that is not sealed to the reader. Null when none did. */
  signerIn(previous: Keyring): Identifier | null {
    if (this.isSignedBy(previous.body.recovery.signingKey)) return recoveryIdentifier
    if (this.isSignedTwice) return null
    return previous.body.devices.find(({ seen, signingKey }) => !seen && this.isSignedBy(signingKey))?.identifier ?? null
  }

  isSignedBy(key: Uint8Array): boolean {
    return this.#isSigned('qorvel/v1/keyring', key, this.#signatureAt)
  }

  /** By new words, on top of the first signature. */
  isSignedAgainBy(key: Uint8Array): boolean {
    return this.#isSigned('qorvel/v1/new-code', key, this.#signatureAt + signatureBytes)
  }

  #isSigned(label: string, key: Uint8Array, at: number): boolean {
    return ed25519Verify(key, concat(ascii(label), this.bytes.subarray(0, at)), this.bytes.subarray(at, at + signatureBytes))
  }

  #recipientAt(index: number): number {
    return envelopesAt + index * recipientBytes
  }

  #envelope(index: number): Bytes {
    return this.bytes.slice(this.#recipientAt(index) + 16, this.#recipientAt(index + 1))
  }
}

/**
 * Signed by an active device of `previous`, or by its words, under the key that `previous` gives for it. Only the words change the words:
 * the new ones then sign on top, to show that whoever holds them agrees and to give them a keyring to start from.
 */
function checkSignatures(next: SealedKeyring, body: KeyringBody, previous: Keyring): void {
  const { recovery } = previous.body
  const isByWords = body.signer === recoveryIdentifier
  const signer = isByWords ? recovery.signingKey : previous.signingKeyOf(body.signer)
  const changesCode = !haveSameKeys(body.recovery, recovery)
  if (!signer || (changesCode && !isByWords)) refuse('author')
  if (next.isSignedTwice !== changesCode || !next.isSignedBy(signer)) refuse('signature')
  if (changesCode && !next.isSignedAgainBy(body.recovery.signingKey)) refuse('signature')
}

/** Refuses what no signer may do to `previous`, the list of before. */
function checkFollows(body: KeyringBody, previous: KeyringBody, isSameEpoch: boolean): void {
  const now = new Map(body.devices.map((device) => [device.identifier, device]))
  const before = new Set(previous.devices.map(({ identifier }) => identifier))
  if (previous.devices.some(({ identifier, seen }) => seen && now.get(identifier)?.seen === null)) refuse('returned')
  const follows = (old: KeyringDevice): boolean => {
    const device = now.get(old.identifier)
    return !!device && haveSameKeys(device, old) && device.addedBy === old.addedBy && (!old.seen || JSON.stringify(device.seen) === JSON.stringify(old.seen))
  }
  const areAdded = body.devices.every(({ identifier, seen, addedBy }) => before.has(identifier) || (!seen && addedBy === body.signer))
  const signerStays = body.signer === recoveryIdentifier || now.get(body.signer)?.seen === null
  const byWords = body.signer === recoveryIdentifier
  const hasRoom = byWords || body.devices.length <= Math.max(mostDevicesByDevice, previous.devices.length)
  if (!previous.devices.every(follows) || !areAdded || !signerStays || !hasRoom) refuse('content')
  // Whoever loses its place must not read what comes next.
  const revoked = ({ devices }: KeyringBody) => devices.filter(({ seen }) => seen).length
  const needsNewKey = !haveSameKeys(body.recovery, previous.recovery) || revoked(body) > revoked(previous)
  // Each key stays in the keyring for good. A device that could draw them at will would fill it.
  if (isSameEpoch ? needsNewKey : !byWords && !needsNewKey) refuse('epoch')
}

/** The vault key stays with its epoch and changes with it, and the earlier ones stay where they were. */
function checkVaultKeys(next: SealedKeyring, { body, vaultKey }: Inside, previous: Keyring): void {
  const added = body.oldKeys.length - previous.body.oldKeys.length
  const before = openOldKeys(body.oldKeys.slice(0, added), vaultKey, next)
  try {
    if (!areSame(before, previous.vaultKey) || (added > 0 && areSame(vaultKey, previous.vaultKey))) refuse('content')
  } finally {
    before.close()
  }
  if (!previous.body.oldKeys.every((old, index) => areEqual(old, body.oldKeys[added + index]!))) refuse('content')
}

/** Opens `oldKeys` in turn, the first with `vaultKey`, and gives the key inside the last one, or a copy of `vaultKey` when there is none. */
function openOldKeys(oldKeys: Bytes[], vaultKey: Secret, { vault, epoch }: { vault: Identifier; epoch: number }): Secret {
  let key = new Secret(vaultKey.read((bytes) => bytes.slice()))
  oldKeys.forEach((wrapped, index) => {
    const last = key
    try {
      key = unwrapVaultKey(wrapped, last, vault, epoch - index)
    } catch (error) {
      // An envelope opened: the keyring itself says something wrong.
      throw error instanceof RefusedBytes ? new RefusedBytes('content') : error
    } finally {
      last.close()
    }
  })
  return key
}

export const areEqual = (one: Uint8Array, other: Uint8Array): boolean => hex(one) === hex(other)
export const haveSameKeys = (one: RecoveryPublicKeys, other: RecoveryPublicKeys): boolean => areEqual(one.sealingKey, other.sealingKey) && areEqual(one.signingKey, other.signingKey)
/** Two secrets are compared by their hash: the time it takes tells nothing of either. */
const areSame = (one: Secret, other: Secret): boolean => areEqual(one.read((bytes) => sha256(bytes)), other.read((bytes) => sha256(bytes)))

function refuse(check: Check): never {
  throw new RefusedBytes(check)
}
