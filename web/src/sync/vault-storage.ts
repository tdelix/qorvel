import type { Bytes } from '../crypto/bytes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import type { Secret } from '../crypto/secret.ts'
import { ask, StorageRefusal } from './storage.ts'

/** What the storage holds of one vault, for a device that has its token. It gives bytes that prove nothing: `Keyring` checks them. */
export class VaultStorage {
  readonly #path: string
  readonly #token: Secret

  constructor(vault: Identifier, deviceToken: Secret) {
    this.#path = `/vaults/${vault}/keyring`
    this.#token = deviceToken
  }

  /** The keyring in force. */
  async keyring(): Promise<Bytes> {
    return (await ask({ method: 'GET', path: this.#path, expected: [200], token: this.#token })).bytes
  }

  /** One version of the keyring, to follow them one by one; null when the storage has none of that number. */
  async keyringVersion(version: number): Promise<Bytes | null> {
    try {
      return (await ask({ method: 'GET', path: `${this.#path}/${version}`, expected: [200], token: this.#token })).bytes
    } catch (error) {
      if (error instanceof StorageRefusal && error.is(404, 'not_found')) return null
      throw error
    }
  }

  /**
   * Puts `next` in force if the one in force is still `version`. False when another came first: read it, and make the change again, unless
   * it is `next` itself, sent before by an ask whose answer was lost.
   */
  async swapKeyring(version: number, next: Uint8Array): Promise<boolean> {
    try {
      await ask({ method: 'PUT', path: this.#path, expected: [204], token: this.#token, ifMatch: version, body: next })
      return true
    } catch (error) {
      if (error instanceof StorageRefusal && error.is(412, 'keyring_changed')) return false
      throw error
    }
  }
}
