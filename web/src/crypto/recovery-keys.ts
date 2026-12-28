import { ascii, type Bytes } from './bytes.ts'
import { ed25519PublicKey } from './ed25519.ts'
import { hkdfSha256, sha256 } from './hash.ts'
import type { RecoveryPublicKeys } from './keyring-body.ts'
import { isOrigin } from './origin.ts'
import { requireSize, type Secret } from './secret.ts'
import { x25519PublicKey } from './x25519.ts'

/** The caller closes the private key. */
export type KeyPair = { publicKey: Bytes; privateKey: Secret }

const label = (use: string) => ascii(`qorvel/v1/${use}`)

/**
 * What the 24 words of a vault give. It holds the master key, which is never stored: it lives as long as a restore, the creation of the
 * vault or a change of code, and `close` wipes it. Whatever it gives is the caller's to close.
 */
export class RecoveryKeys {
  readonly #masterKey: Secret

  /** From the 32 bytes of the words, which stay the caller's to close. */
  constructor(entropy: Secret) {
    requireSize('a recovery code', entropy, 32)
    this.#masterKey = hkdfSha256(entropy, label('mk'), 32, sha256(label('mk-salt')))
  }

  /** X25519, to which the vault keys and the backups are sealed. */
  sealingPair(): KeyPair {
    const privateKey = this.#derive('recovery-x25519', 32)
    return { publicKey: x25519PublicKey(privateKey), privateKey }
  }

  /** Ed25519, whose signature takes the vault back whatever the devices did. The private key is the seed. */
  signingPair(): KeyPair {
    const privateKey = this.#derive('recovery-ed25519', 32)
    return { publicKey: ed25519PublicKey(privateKey), privateKey }
  }

  /** Those that a vault of these words gives of them to its devices. */
  publicKeys(): RecoveryPublicKeys {
    const [sealing, signing] = [this.sealingPair(), this.signingPair()]
    sealing.privateKey.close()
    signing.privateKey.close()
    return { sealingKey: sealing.publicKey, signingKey: signing.publicKey }
  }

  /** The identifier of a vault created with these words. A vault keeps its own when its words change: restoring never uses this one. */
  newVaultId(): Bytes {
    return this.#public('vault-id')
  }

  /** Name of the file that leads from these words to their vault, on a storage made of files. */
  locator(): Bytes {
    return this.#public('locator')
  }

  /** Shown to the storage at `origin`, and to no other: one storage cannot pass for the user before another. */
  storeToken(origin: string): Secret {
    if (!isOrigin(origin)) throw new RangeError('not the origin of a storage')
    return this.#derive(`store-auth${origin}`, 32)
  }

  close(): void {
    this.#masterKey.close()
  }

  #derive(use: string, length: number): Secret {
    return hkdfSha256(this.#masterKey, label(use), length)
  }

  #public(use: string): Bytes {
    const derived = this.#derive(use, 16)
    try {
      return derived.read((bytes) => bytes.slice())
    } finally {
      derived.close()
    }
  }
}
