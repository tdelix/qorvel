// What both sides of a pairing have in common. The host is the device of the vault that adds another, the guest is the one that is added.
import { keyBytes } from './aead.ts'
import { ascii, concat, hex, readU16, withLength, type Bytes } from './bytes.ts'
import { hkdfSha256, sha256 } from './hash.ts'
import { identifierBytes, identifierOf, recoveryIdentifier, type Identifier } from './identifier.ts'
import type { KeyringDevice } from './keyring-body.ts'
import { RefusedBytes } from './refused.ts'
import { requireSize, Secret } from './secret.ts'
import type { ShortCode } from './short-code.ts'
import { isLowOrder } from './x25519.ts'

/** The public part of a device: what its peer needs to seal to it and to know its signature. */
export type PairingKeys = Pick<KeyringDevice, 'identifier' | 'sealingKey' | 'signingKey'>
/** The guest as it presents itself. The host shows its two texts before the user says yes: they are short, on one line. */
export type PairingDevice = PairingKeys & Pick<KeyringDevice, 'name' | 'platform'>

/** Who shows what: the host a QR code, or the host a short code that the user types. No message of one is good in another. */
export type PairingCase = 'qr' | 'shortCode'
const caseBytes = { qr: 1, shortCode: 3 }

/** The one attempt that a message belongs to. */
export type PairingPlace = { case: PairingCase; mailbox: Identifier }

const identifierSize = 16
export const devicePublicBytes = identifierSize + 2 * keyBytes
const longestText = 64
/** What the guest says of itself, at least and at most: its keys, then two texts of 1 to 64 bytes, each after its length. */
export const describedBytes = [devicePublicBytes + 2 * (2 + 1), devicePublicBytes + 2 * (2 + longestText)] as const

export const label = (use: string): Bytes => ascii(`qorvel/v1/pair-${use}`)
export const placeBytes = ({ case: shown, mailbox }: PairingPlace): Bytes => concat(new Uint8Array([caseBytes[shown]]), identifierBytes(mailbox))

/** The mailbox that a short code names. */
export function mailboxOf(code: ShortCode): Identifier {
  const [typed, name] = [new Secret(ascii(code)), label('box')]
  const drawn = hkdfSha256(typed, name, identifierSize)
  typed.close()
  try {
    return drawn.read(identifierOf)
  } finally {
    drawn.close()
  }
}

export const publicBytes = ({ identifier, sealingKey, signingKey }: PairingKeys): Bytes => concat(identifierBytes(identifier), sealingKey, signingKey)

/** Whether no keyring takes them: the identifier of the recovery keys, a key to which nothing can be sealed, one key for both uses. */
const areUnusable = ({ identifier, sealingKey, signingKey }: PairingKeys): boolean =>
  identifier === recoveryIdentifier || isLowOrder(sealingKey) || hex(sealingKey) === hex(signingKey)

/** Fails for a device that its peer would refuse, which is a mistake in this code. */
export function requireKeys(keys: PairingKeys): void {
  requireSize('a public key', { size: keys.sealingKey.length }, keyBytes)
  requireSize('a public key', { size: keys.signingKey.length }, keyBytes)
  if (areUnusable(keys)) throw new RangeError('no keyring takes this device')
}

/** What a peer says its public part is, null for one that no keyring takes. */
export function readKeys(bytes: Uint8Array, at: number): PairingKeys | null {
  const [sealingKeyAt, signingKeyAt] = [at + identifierSize, at + identifierSize + keyBytes]
  const keys = {
    identifier: identifierOf(bytes.subarray(at, sealingKeyAt)),
    sealingKey: new Uint8Array(bytes.subarray(sealingKeyAt, signingKeyAt)),
    signingKey: new Uint8Array(bytes.subarray(signingKeyAt, signingKeyAt + keyBytes)),
  }
  return areUnusable(keys) ? null : keys
}

/** Whether they have anything in common, a key of one use for the other included: two devices of a vault have nothing. */
export function overlap(one: PairingKeys, other: PairingKeys): boolean {
  const keys = [hex(other.sealingKey), hex(other.signingKey)]
  return one.identifier === other.identifier || keys.includes(hex(one.sealingKey)) || keys.includes(hex(one.signingKey))
}

/** What a name would show nothing of, or that would have it show as something else, halves of a character included. The list of the format is closed. */
const notShown = /[\u0000-\u001f\u007f-\u009f\u00ad\u061c\u200b\u200c\u200e\u200f\u2028-\u202e\u2060-\u206f\ufeff\p{Cs}]/u
/** Spaces, and what chooses between two pictures of the character before it. */
const emptySpace = /^[ \u00a0\u2000-\u200a\u202f\u205f\u3000\ufe00-\ufe0f]*$/
const joiner = '\u200d'
/** What stands on either side of a joiner in an emoji made of several, by UTF-16 unit: a symbol, half of a character past U+FFFF, or what asks for a picture. */
const inEmoji = /^[\u2190-\u2bff\ud800-\udfff\ufe0f]$/

/** Whether a reader takes this text for a name or a platform, in a pairing and in a keyring. */
export function isShown(text: string): boolean {
  const size = new TextEncoder().encode(text).length
  if (size < 1 || size > longestText || notShown.test(text) || emptySpace.test(text)) return false
  return [...Array(text.length).keys()].every((at) => text[at] !== joiner || (inEmoji.test(text[at - 1] ?? '') && inEmoji.test(text[at + 1] ?? '')))
}

export function describe(device: PairingDevice): Bytes {
  requireKeys(device)
  const { name, platform } = device
  if (!isShown(name) || !isShown(platform)) throw new RangeError(`a name has 1 to ${longestText} bytes, on one line`)
  return concat(publicBytes(device), ...[name, platform].map((text) => withLength(new TextEncoder().encode(text))))
}

/** Refused unless `bytes` are those of a device, to the last one. */
export function readDescribed(bytes: Uint8Array): PairingDevice {
  const keys = bytes.length < devicePublicBytes ? null : readKeys(bytes, 0)
  const name = textAt(bytes, devicePublicBytes)
  const platform = name && textAt(bytes, name.end)
  if (!keys || !platform || platform.end !== bytes.length) throw new RefusedBytes('content')
  return { ...keys, name: name.text, platform: platform.text }
}

function textAt(bytes: Uint8Array, at: number): { text: string; end: number } | null {
  if (at + 2 > bytes.length) return null
  const end = at + 2 + readU16(bytes, at)
  if (end > bytes.length) return null
  try {
    // A mark at the start is a character like another: it is hashed with the rest.
    const text = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes.subarray(at + 2, end))
    return isShown(text) ? { text, end } : null
  } catch {
    return null
  }
}

/** What binds the guest to `guestKey` and to what it says of itself. */
export const commitmentTo = (place: PairingPlace, guestKey: Uint8Array, described: Uint8Array): Bytes => sha256(label('commit'), placeBytes(place), guestKey, described)

export type Agreed = {
  place: PairingPlace
  vault: Identifier
  /** Empty for a storage that has none. */
  origin: string
  hostKey: Uint8Array
  hostNonce: Uint8Array
  guestKey: Uint8Array
  host: PairingKeys
  /** The guest as `describe` writes it. */
  described: Uint8Array
}

/** Everything both sides have to agree on. */
export const transcriptOf = ({ place, vault, origin, hostKey, hostNonce, guestKey, host, described }: Agreed): Bytes =>
  concat(
    ...[label('transcript'), new Uint8Array([caseBytes[place.case]]), identifierBytes(vault), withLength(ascii(origin)), identifierBytes(place.mailbox)],
    ...[hostKey, hostNonce, guestKey, publicBytes(host), described],
  )

/** Six digits that the user compares on both screens. Never typed, sent nor logged. */
export function confirmationCode(transcript: Bytes): string {
  const all = new Secret(transcript.slice())
  const drawn = hkdfSha256(all, ascii('qorvel/v1/sas'), 8)
  all.close()
  try {
    return drawn.read((bytes) => new DataView(bytes.buffer, bytes.byteOffset).getBigUint64(0) % 1_000_000n).toString().padStart(6, '0')
  } finally {
    drawn.close()
  }
}
