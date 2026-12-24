import type { Bytes } from '../crypto/bytes.ts'
import { Keyring, SealedKeyring, type KeyringReader } from '../crypto/keyring.ts'
import type { PairingKeys } from '../crypto/pairing.ts'
import type { JoinedVault } from '../crypto/pairing-guest.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import type { VaultStorage } from './vault-storage.ts'

/** How many versions the others may have signed while this device waited: far more than anyone does in that time. */
const mostPassedOver = 64

/**
 * The last keyring that the host of a pairing signed, then each that follows, up to the one in force: what a device that it let in, `self`, starts from. Another device
 * may have changed the vault since: what it signed is passed over on the way down, as long as this one has its place there. The key of the last one alone is open, and the
 * caller closes it. Null when the storage has not all of them, gives something else, or has more of them than there can be. Fails as the storage does, and with the
 * reason of `signal`.
 */
export async function readFromHost(
  storage: Pick<VaultStorage, 'keyring' | 'keyringVersion'>,
  { vault, host }: Pick<JoinedVault, 'vault' | 'host'>,
  self: PairingKeys,
  reader: KeyringReader,
  signal: AbortSignal,
): Promise<Keyring[] | null> {
  const taken: Keyring[] = []
  let isGiven = false
  try {
    const inForce = await storage.keyring()
    const last = new SealedKeyring(inForce).version
    const versionAt = async (version: number): Promise<Bytes | null> => {
      signal.throwIfAborted()
      return version === last ? inForce : version > 0 ? storage.keyringVersion(version) : null
    }
    let version = last
    while (taken.length === 0) {
      const bytes = await versionAt(version)
      // Any other version would lead round and round.
      if (!bytes || new SealedKeyring(bytes).version !== version) return null
      try {
        taken.push(await Keyring.openFromHost(bytes, vault, host, self, reader))
      } catch (error) {
        if (!(error instanceof RefusedBytes) || error.check !== 'author') throw error
        if (last - --version > mostPassedOver) return null
      }
    }
    while (version < last) {
      const bytes = await versionAt(++version)
      const next = bytes && (await taken.at(-1)!.openNext(bytes, reader))
      if (!next) return null
      taken.at(-1)!.close()
      taken.push(next)
    }
    isGiven = true
    return taken
  } catch (error) {
    if (error instanceof RefusedBytes) return null
    throw error
  } finally {
    if (!isGiven) taken.at(-1)?.close()
  }
}
