import { ascii, base64url, concat, readBase64url, readU16, withLength, type Bytes } from './bytes.ts'
import { identifierBytes, identifierOf, type Identifier } from './identifier.ts'
import { isOrigin } from './origin.ts'
import { RefusedBytes } from './refused.ts'
import { Secret } from './secret.ts'

/** What the QR code of the host holds. Whoever sees it can take the place of the guest: only the confirmation code then tells. */
export type PairingLink = {
  mailbox: Identifier
  /** The X25519 key of the host for this attempt. */
  hostKey: Bytes
  /** Good for one attempt. Never shown, kept nor logged. */
  secret: Secret
  /** Where the storage is. Its form is checked; whether it can be trusted is not known. */
  origin: string
}

const prefix = 'QORVEL:'
const version = 1
const hostShows = 1
const mailboxAt = 2
const hostKeyAt = 18
const secretAt = 50
const lengthAt = 66
const originAt = 68

/** The text of the QR code. */
export function writePairingLink({ mailbox, hostKey, secret, origin }: PairingLink): string {
  const bytes = secret.read((shown) => concat(new Uint8Array([version, hostShows]), identifierBytes(mailbox), hostKey, shown, withLength(ascii(origin))))
  const text = prefix + base64url(bytes)
  bytes.fill(0)
  return text
}

/**
 * Refused unless `text` is what `writePairingLink` gives: any QR code can come here. The key alone is not looked at: that takes libsodium,
 * and whoever answers the code does it.
 */
export function readPairingLink(text: string): PairingLink {
  const written = text.startsWith(prefix) ? text.slice(prefix.length) : null
  if (written === '') throw new RefusedBytes('length')
  const bytes = written && readBase64url(written)
  if (!bytes) throw new RefusedBytes('content')
  try {
    if (bytes[0] !== version) throw new RefusedBytes('version')
    if (bytes.length > 1 && bytes[1] !== hostShows) throw new RefusedBytes('content')
    if (bytes.length < originAt || bytes.length !== originAt + readU16(bytes, lengthAt)) throw new RefusedBytes('length')
    const origin = String.fromCharCode(...bytes.subarray(originAt))
    if (!isOrigin(origin)) throw new RefusedBytes('content')
    return { mailbox: identifierOf(bytes.subarray(mailboxAt, hostKeyAt)), hostKey: bytes.slice(hostKeyAt, secretAt), secret: new Secret(bytes.slice(secretAt, lengthAt)), origin }
  } finally {
    bytes.fill(0)
  }
}
