import { readBase64url } from '../crypto/bytes.ts'
import { isOrigin } from '../crypto/origin.ts'

/** What the TV puts in its QR code: spec/crypto/pairing-v1.md, § 3, case 1. */
export type PairingCode = {
  mailbox: Uint8Array
  /** The TV's X25519 key for this attempt. */
  key: Uint8Array
  /** Good for one attempt. Never shown, kept or logged. */
  secret: Uint8Array
  /** Where the storage is. Its form is checked; whether it can be trusted is not known. */
  origin: string
}

const prefix = 'QORVEL:'
const version = 1
/** The TV shows, this device reads. The other cases are not for a web page. */
const shownByTheTv = 1

/** Reads the text of a QR code, which anyone may have made: null unless every byte is as expected. */
export function readPairingCode(text: string): PairingCode | null {
  if (!text.startsWith(prefix)) return null
  const bytes = readBase64url(text.slice(prefix.length))
  if (!bytes || bytes[0] !== version || bytes[1] !== shownByTheTv || bytes.length < 68) return null
  const address = bytes.subarray(68)
  if (address.length !== bytes[66]! * 256 + bytes[67]!) return null
  const origin = String.fromCharCode(...address)
  if (!isOrigin(origin)) return null
  return { mailbox: bytes.slice(2, 18), key: bytes.slice(18, 50), secret: bytes.slice(50, 66), origin }
}

/** The short code as the TV made it, whatever the case, spaces and hyphens typed, or null if it cannot be one. */
export function readShortCode(typed: string): string | null {
  const code = typed.replace(/[\s-]/g, '')
  return /^[A-HJ-NP-Z2-9]{10}$/i.test(code) ? code.toUpperCase() : null
}
