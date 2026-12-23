import { keyBytes } from './aead.ts'
import type { Bytes } from './bytes.ts'
import { publicKeyBytes } from './device-keys.ts'
import { RefusedBytes } from './refused.ts'
import { requireSize, Secret } from './secret.ts'
import { sodium } from './sodium.ts'

/** Whoever holds an X25519 private key: it computes the shared secret, and the key itself may be out of reach. */
export type Recipient = {
  publicKey: Bytes
  /** Refused when the secret is zero, which a public key of low order gives with every private key. The caller closes the secret. */
  agree(publicKey: Uint8Array): Promise<Secret>
}

/** The public key of any 32 bytes: X25519 itself sets the bits that have to be. */
export function x25519PublicKey(privateKey: Secret): Bytes {
  requireSize('a private key', privateKey, keyBytes)
  return privateKey.read((bytes) => sodium.crypto_scalarmult_base(bytes) as Bytes)
}

/** A key held as bytes: that of the 24 words, or one made for a single envelope. */
export function recipientOf(privateKey: Secret): Recipient {
  return {
    publicKey: x25519PublicKey(privateKey),
    agree: async (publicKey) => x25519(privateKey, publicKey),
  }
}

/** The shared secret, which the caller closes. Refused when it is zero, which a public key of low order gives with every private key. */
export function x25519(privateKey: Secret, publicKey: Uint8Array): Secret {
  requireSize('a private key', privateKey, keyBytes)
  requireSize('a public key', { size: publicKey.length }, keyBytes)
  return privateKey.read((bytes) => {
    try {
      return new Secret(sodium.crypto_scalarmult(bytes, publicKey) as Bytes)
    } catch {
      // Both sizes are right: libsodium refuses the zero secret only.
      throw new RefusedBytes('publicKey')
    }
  })
}

/** Whether nothing can be sealed to `publicKey`: every private key gives zero with it, so any one tells. */
export function isLowOrder(publicKey: Uint8Array): boolean {
  try {
    x25519(new Secret(new Uint8Array(keyBytes)), publicKey).close()
    return false
  } catch (error) {
    if (error instanceof RefusedBytes) return true
    throw error
  }
}

/** The key of this device, which the browser keeps and never gives. */
export async function deviceRecipient(pair: CryptoKeyPair): Promise<Recipient> {
  return {
    publicKey: await publicKeyBytes(pair),
    async agree(publicKey) {
      requireSize('a public key', { size: publicKey.length }, keyBytes)
      const other = await crypto.subtle.importKey('raw', new Uint8Array(publicKey), 'X25519', false, [])
      let shared
      try {
        shared = new Uint8Array(await crypto.subtle.deriveBits({ name: 'X25519', public: other }, pair.privateKey, 256))
      } catch (error) {
        // What the browser throws for the zero secret. A key that may not be used so is a mistake in this code.
        if ((error as Error).name === 'OperationError') throw new RefusedBytes('publicKey')
        throw error
      }
      // Browsers of before the check became part of the standard give the zeros.
      if (shared.every((byte) => byte === 0)) throw new RefusedBytes('publicKey')
      return new Secret(shared)
    },
  }
}
