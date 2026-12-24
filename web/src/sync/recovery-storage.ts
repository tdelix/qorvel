import { parseIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { Secret } from '../crypto/secret.ts'
import { ask, deviceTokenIn, jsonIn, StorageRefusal } from './storage.ts'
import { VaultStorage } from './vault-storage.ts'

/** What whoever holds the 24 words asks of the storage. `token` is the one that the words give for it, which nothing else is shown. */
export const recoveryStorage = {
  /** The vault of the words, null when the storage knows none. It proves nothing: its keyring is to be opened with the words. */
  async findVault(token: Secret): Promise<Identifier | null> {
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

  /** As that of `VaultStorage`, but that the words may follow any version there is: those after it are set aside, whoever signed them. */
  swapKeyring: (vault: Identifier, version: number, next: Uint8Array, token: Secret): Promise<boolean> => new VaultStorage(vault, token).swapKeyring(version, next),

  /** `vault`, as the device of this token reaches it. */
  open: (vault: Identifier, deviceToken: Secret): Pick<VaultStorage, 'keyring' | 'keyringVersion' | 'readSince' | 'dropDevice'> => new VaultStorage(vault, deviceToken),
}
export type RecoveryStorage = typeof recoveryStorage
