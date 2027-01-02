import { ascii, hex, randomBytes, type Bytes } from '../crypto/bytes.ts'

/** What the vault keeps of a PIN, in hexadecimal. So few digits are soon found back from it: it is shown and logged nowhere. */
export type KeptPin = { hash: string; salt: string }

/** As in the app: each try costs so many. */
const usualRounds = 10_000

/** Whether the app would take it for a PIN: 4 to 8 digits, from 0 to 9. */
export const isPin = (typed: string): boolean => /^[0-9]{4,8}$/.test(typed)

/** PBKDF2 with HMAC-SHA256, on 32 bytes: the same as in the app, which a PIN made here has to open. */
export async function hashOfPin(pin: string, salt: Bytes, rounds = usualRounds): Promise<Bytes> {
  const key = await crypto.subtle.importKey('raw', ascii(pin), 'PBKDF2', false, ['deriveBits'])
  return new Uint8Array(await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: rounds }, key, 256))
}

/** `pin` as it is kept, with a salt of its own. */
export async function keptPin(pin: string): Promise<KeptPin> {
  const salt = randomBytes(16)
  return { hash: hex(await hashOfPin(pin, salt)), salt: hex(salt) }
}

const written = /^([0-9a-f]{2})+$/

/** What a profile says of its PIN, null when a part of it is missing or cannot be read: it has none then, as in the app. */
export const readPin = (hash: unknown, salt: unknown): KeptPin | null => (typeof hash === 'string' && typeof salt === 'string' && written.test(hash) && written.test(salt) ? { hash, salt } : null)

export const isRightPin = async (pin: string, { hash, salt }: KeptPin): Promise<boolean> => hex(await hashOfPin(pin, Uint8Array.from(salt.match(/../g)!, (pair) => parseInt(pair, 16)))) === hash
