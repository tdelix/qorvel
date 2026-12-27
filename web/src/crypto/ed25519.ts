import { keyBytes } from './aead.ts'
import type { Bytes } from './bytes.ts'
import { requireSize, type Secret } from './secret.ts'
import { sodium } from './sodium.ts'

export const signatureBytes = 64

/** Whoever holds an Ed25519 private key, which may be out of reach. */
export type Signer = { sign(message: Uint8Array): Promise<Bytes> }

/** The public key of the pair that `seed`, the private key of RFC 8032, gives. */
export const ed25519PublicKey = (seed: Secret): Bytes => withKeyPair(seed, (publicKey) => publicKey as Bytes)

/** A key held as bytes: that of the 24 words. */
export function signerOf(seed: Secret): Signer {
  requireSize('a private key', seed, keyBytes)
  return { sign: async (message) => withKeyPair(seed, (_, secretKey) => sodium.crypto_sign_detached(message, secretKey) as Bytes) }
}

/** The key of this device, which the browser keeps and never gives. */
export const deviceSigner = (privateKey: CryptoKey): Signer => ({
  sign: async (message) => new Uint8Array(await crypto.subtle.sign('Ed25519', privateKey, new Uint8Array(message))),
})

/**
 * Whether the holder of `publicKey` signed `message`. Never asked of the browser: browsers disagree on keys and signatures that are not
 * canonical or are of small order, and every device has to give the same verdict.
 */
export function ed25519Verify(publicKey: Uint8Array, message: Uint8Array, signature: Uint8Array): boolean {
  // The library throws for a wrong size, where the other devices say no.
  if (publicKey.length !== keyBytes || signature.length !== signatureBytes) return false
  return sodium.crypto_sign_verify_detached(signature, message, publicKey)
}

/** libsodium signs with the seed followed by the public key; that array lives for the time of `use`. */
function withKeyPair<Result>(seed: Secret, use: (publicKey: Uint8Array, secretKey: Uint8Array) => Result): Result {
  requireSize('a private key', seed, keyBytes)
  const { publicKey, privateKey } = seed.read((bytes) => sodium.crypto_sign_seed_keypair(bytes))
  try {
    return use(publicKey, privateKey)
  } finally {
    privateKey.fill(0)
  }
}
