import { base64url, readBase64url, type Bytes } from '../crypto/bytes.ts'
import { sha256 } from '../crypto/hash.ts'
import { parseIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { Secret } from '../crypto/secret.ts'
import { pace } from './storage-pace.ts'
import { ask, deviceTokenIn, jsonIn, StorageRefusal } from './storage.ts'
import { VaultStorage } from './vault-storage.ts'

/** What whoever holds the 24 words asks of the storage. `token` is the one that the words give for it, which nothing else is shown. */
export const recoveryStorage = {
  /** The vault of the words, null when the storage knows none. It proves nothing: its keyring is to be opened with the words. */
  async findVault(token: Secret): Promise<Identifier | null> {
    // The user is there, and waits.
    pace.askAgain()
    try {
      const vault = parseIdentifier(jsonIn((await ask({ method: 'GET', path: '/recovery', expected: [200], token })).bytes)['vault'])
      if (!vault) throw new StorageRefusal(200)
      return vault
    } catch (error) {
      if (error instanceof StorageRefusal && error.status === 401) return null
      throw error
    }
  },

  /** The token of `device`, new in `vault`, given once: when the answer is lost, so is the place of that identifier. The caller closes it. */
  async addDevice(vault: Identifier, device: Identifier, token: Secret): Promise<Secret> {
    const { status, bytes } = await ask({ method: 'POST', path: `/vaults/${vault}/devices`, expected: [201], token, body: { device } })
    return deviceTokenIn(bytes, status)
  },

  /**
   * Has the storage cut every device of `vault` off but those of `kept`, all at once, and gives the hash of the keyring in force then. `last` is the last keyring that holds and `noise` what is
   * after it, null when it is in force. When anything else is there, that is `changed` and nobody is cut off. A storage that knows of no such thing is an `oldStorage`: it would do a part of
   * what is needed, and say nothing of the rest. The same ask again does no harm.
   */
  async keepOnly(vault: Identifier, kept: Identifier[], last: { version: number; bytes: Uint8Array }, noise: Uint8Array | null, token: Secret): Promise<Bytes | 'changed' | 'oldStorage'> {
    // As above: the user is there.
    pace.askAgain()
    const seen = { version: last.version, hash: base64url(sha256(last.bytes)), ...(noise && { noise: base64url(sha256(noise)) }) }
    try {
      const { status, headers } = await ask({ method: 'PUT', path: `/vaults/${vault}/kept-devices`, expected: [204], token, body: { kept, ...seen } })
      const hash = readBase64url(headers.get('X-QorveL-Keyring-Hash') ?? '')
      if (hash?.length !== 32) throw new StorageRefusal(status)
      return hash
    } catch (error) {
      if (!(error instanceof StorageRefusal)) throw error
      if (error.is(412, 'keyring_changed')) return 'changed'
      if (error.status === 404 || error.status === 405) return 'oldStorage'
      throw error
    }
  },

  /** As that of `VaultStorage`, but that the words may follow any version there is: those after it, up to `inForce`, are set aside, whoever signed them. */
  swapKeyring: (vault: Identifier, version: number, inForce: Uint8Array, next: Uint8Array, token: Secret): Promise<boolean> =>
    new VaultStorage(vault, token).swapKeyring(version, next, inForce),

  /**
   * Has `vault` answer to the words of `newTokenHash` from now on, and no more to those of `token`, together with the keyring `next` that says so, in the place of the one of `version`: both or
   * neither. False when the storage refuses.
   */
  async changeCode(vault: Identifier, version: number, next: Uint8Array, token: Secret, newTokenHash: Uint8Array): Promise<boolean> {
    pace.askAgain()
    try {
      await ask({ method: 'PUT', path: `/vaults/${vault}/recovery`, expected: [204], token, ifMatch: version, body: { keyring: base64url(next), recoveryTokenHash: base64url(newTokenHash) } })
      return true
    } catch (error) {
      if (error instanceof StorageRefusal && [401, 403, 409, 412].includes(error.status)) return false
      throw error
    }
  },

  /** `vault`, as the device of this token reaches it. */
  open: (vault: Identifier, deviceToken: Secret): Pick<VaultStorage, 'keyringInForce' | 'keyringVersion' | 'readSince' | 'snapshots' | 'dropDevice'> => new VaultStorage(vault, deviceToken),
}
/** What it takes to join. */
export type RecoveryStorage = Omit<typeof recoveryStorage, 'changeCode'>
/** What it takes to give the vault other words. */
export type CodeStorage = Pick<typeof recoveryStorage, 'findVault' | 'keepOnly' | 'changeCode'>
