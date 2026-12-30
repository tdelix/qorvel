import vectors from '../../../spec/crypto/vectors-v1.json' with { type: 'json' }
import { base64url, hex, type Bytes } from '../../src/crypto/bytes.ts'
import { parseIdentifier, type Identifier } from '../../src/crypto/identifier.ts'
import { RefusedBytes } from '../../src/crypto/refused.ts'
import { Secret } from '../../src/crypto/secret.ts'
import { JsonNumber } from '../../src/crypto/signed-json.ts'
import { sodium } from '../../src/crypto/sodium.ts'

/** Tests by name, played by Node as well as by a page in a browser: each fails by throwing. */
export type Checks = Record<string, () => void | Promise<void>>

export type Vectors = typeof vectors
export const groups = Object.keys(vectors).filter((name) => name !== 'version')
export const played = new Set<string>()

/** The cases of a group. A missing or empty one fails rather than prove nothing. */
export function group<Name extends keyof Vectors>(name: Name): Vectors[Name] {
  played.add(name)
  const cases = vectors[name]
  if (!Array.isArray(cases) || cases.length === 0) throw new Error(`no case in ${name}`)
  return cases
}

export const bytes = (written: string): Bytes => Uint8Array.from(written.match(/../g) ?? [], (pair) => parseInt(pair, 16))
export const secret = (written: string): Secret => new Secret(bytes(written))
export function identifier(written: string): Identifier {
  const read = parseIdentifier(written)
  if (!read) throw new Error(`${written} is no identifier`)
  return read
}
/** A byte array is compared by its hexadecimal digits, a number that kept its text as any other. */
const plain = (value: unknown): string =>
  JSON.stringify(value instanceof Uint8Array ? hex(value) : value instanceof Secret ? value.read(hex) : value, (_, one) => (one instanceof JsonNumber ? Number(one.text) : one))

export function equal(actual: unknown, expected: unknown, what: string): void {
  const [found, wanted] = [plain(actual), plain(expected)]
  if (found !== wanted) throw new Error(`${what}: ${found?.slice(0, 300)} instead of ${wanted?.slice(0, 300)}`)
}

/** Fails unless `act` is refused by the check that the vectors call so, and by that one. */
export async function refused(check: string, what: string, act: () => unknown): Promise<void> {
  try {
    await act()
  } catch (error) {
    if (error instanceof RefusedBytes) return equal(error.check, check, what)
    throw new Error(`${what}: ${error} instead of a refusal`)
  }
  throw new Error(`${what}: not refused`)
}

/** Fails unless `act` throws an error of this name. */
export async function throws(name: string, what: string, act: () => unknown): Promise<void> {
  try {
    await act()
  } catch (error) {
    return equal((error as Error).name, name, what)
  }
  throw new Error(`${what}: nothing was thrown`)
}

/** A known key as this browser would hold one of its own: it can be used, not read. */
export async function asDeviceKey(curve: 'X25519' | 'Ed25519', privateKey: Bytes, publicKey: Bytes): Promise<CryptoKeyPair> {
  const jwk = { kty: 'OKP', crv: curve, x: base64url(publicKey) }
  return {
    privateKey: await crypto.subtle.importKey('jwk', { ...jwk, d: base64url(privateKey) }, curve, false, curve === 'X25519' ? ['deriveBits'] : ['sign']),
    publicKey: await crypto.subtle.importKey('jwk', jwk, curve, true, curve === 'X25519' ? [] : ['verify']),
  }
}

/** The secrets that `act` used and that are still open once it is over, those it gives back left out. */
export async function secretsLeft(act: () => unknown): Promise<string[]> {
  const used = new Set<Secret>()
  const read = Secret.prototype.read
  Secret.prototype.read = function <Result>(this: Secret, use: (bytes: Bytes) => Result): Result {
    used.add(this)
    return read.call(this, use as never) as Result
  }
  let given
  try {
    given = await act()
  } finally {
    Secret.prototype.read = read
  }
  const isOpen = (used: Secret) => {
    try {
      return used.read((bytes) => bytes.some((byte) => byte !== 0))
    } catch {
      return false
    }
  }
  return [...used].filter((one) => one !== given && isOpen(one)).map((one) => one.read(hex))
}

/** What the secrets that `act` closes held. */
export function secretsWiped(act: () => void): string[] {
  const wiped: string[] = []
  const close = Secret.prototype.close
  Secret.prototype.close = function (this: Secret) {
    try {
      wiped.push(this.read(hex))
    } catch {
      // Closed before.
    }
    close.call(this)
  }
  try {
    act()
  } finally {
    Secret.prototype.close = close
  }
  return wiped
}

/** The shared secrets and the keys that libsodium gives out during `act`, as they are once it is over: wiped or not. */
export async function keysGiven(act: () => Promise<unknown>): Promise<Uint8Array[]> {
  const given: Uint8Array[] = []
  const names = ['crypto_scalarmult', 'crypto_aead_xchacha20poly1305_ietf_decrypt'] as const
  const target = sodium as unknown as Record<string, (...values: unknown[]) => Uint8Array>
  const originals = names.map((name) => [name, target[name]!] as const)
  for (const [name, original] of originals) {
    target[name] = (...values) => {
      const result = original(...values)
      if (result.length === 32) given.push(result)
      return result
    }
  }
  try {
    await act()
  } finally {
    for (const [name, original] of originals) target[name] = original
  }
  return given
}
