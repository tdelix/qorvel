import type { Bytes } from './bytes.ts'
import { RefusedBytes } from './refused.ts'
import { requireSize, type Secret } from './secret.ts'
import { sodium } from './sodium.ts'

export const keyBytes = 32
export const nonceBytes = 24
export const tagBytes = 16

/** Encrypts `plain` with XChaCha20-Poly1305 and binds it to `ad`; the tag follows the ciphertext. A nonce never serves twice under one key. */
export function aeadSeal(key: Secret, nonce: Uint8Array, ad: Uint8Array, plain: Uint8Array): Bytes {
  requireSizes(key, nonce)
  return key.read((bytes) => sodium.crypto_aead_xchacha20poly1305_ietf_encrypt(plain, ad, null, nonce, bytes) as Bytes)
}

/** What `aeadSeal` was given, or a refusal when a bit of `sealed`, of `ad` or of the key is another. */
export function aeadOpen(key: Secret, nonce: Uint8Array, ad: Uint8Array, sealed: Uint8Array): Bytes {
  requireSizes(key, nonce)
  if (sealed.length < tagBytes) throw new RefusedBytes('length')
  return key.read((bytes) => {
    try {
      // Not copied: it may be a key, and whoever takes it over wipes it.
      return sodium.crypto_aead_xchacha20poly1305_ietf_decrypt(null, sealed, ad, nonce, bytes) as Bytes
    } catch {
      // Every size was checked above: only the tag can be wrong.
      throw new RefusedBytes('decryption')
    }
  })
}

function requireSizes(key: Secret, nonce: Uint8Array): void {
  requireSize('a key', key, keyBytes)
  requireSize('a nonce', { size: nonce.length }, nonceBytes)
}
