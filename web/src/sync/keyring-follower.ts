import { hex } from '../crypto/bytes.ts'
import type { Keyring, KeyringReader } from '../crypto/keyring.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import type { VaultStorage } from './vault-storage.ts'

/** `keyring` is the last one that follows from the one held, which it is when none does. */
export type Followed = {
  keyring: Keyring
  /** False when the storage has another in force, that does not follow, or that leaves this device out: nothing is to be read or written then. */
  isInForce: boolean
}

/**
 * Goes from `held` to the keyring in force, one version after the other, each checked against the one before. To be done before anything is read or
 * written. A keyring other than `held` is to be kept in its place, whether it is in force or not: each of them is in the chain, whatever comes after. The
 * caller closes it, as it does `held`.
 */
export async function followKeyring(storage: Pick<VaultStorage, 'keyring' | 'keyringVersion'>, held: Keyring, reader: KeyringReader): Promise<Followed> {
  const inForce = hex(await storage.keyring())
  let keyring = held
  try {
    while (hex(keyring.bytes) !== inForce) {
      const bytes = await storage.keyringVersion(keyring.version + 1)
      const next = bytes && (await openNext(keyring, bytes, reader))
      if (!next) return { keyring, isInForce: false }
      if (keyring !== held) keyring.close()
      keyring = next
    }
    return { keyring, isInForce: true }
  } catch (error) {
    if (keyring !== held) keyring.close()
    throw error
  }
}

async function openNext(keyring: Keyring, bytes: Uint8Array, reader: KeyringReader): Promise<Keyring | null> {
  try {
    return await keyring.openNext(bytes, reader)
  } catch (error) {
    if (error instanceof RefusedBytes) return null
    throw error
  }
}
