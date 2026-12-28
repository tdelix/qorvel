import type { Identifier } from '../crypto/identifier.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { revoked, type KeyringDevice } from '../crypto/keyring-body.ts'
import { nextKeyring } from '../crypto/keyring-writer.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import { inTransaction } from '../database.ts'
import { checkHeld, type OwnDevice } from '../device-store.ts'
import { readHeld } from '../journal-store.ts'
import { settleRemovals } from '../removal-store.ts'
import type { VaultStorage } from './vault-storage.ts'

/** Those of `held` once `leaving` lost their place, but for this browser: what was read of each here is the last that counts. */
export async function devicesWithout({ identifier: self }: Pick<OwnDevice, 'identifier'>, held: Keyring, leaving: ReadonlySet<Identifier>): Promise<KeyringDevice[]> {
  const read = await inTransaction('readonly', ['device', 'seen'], async (store) => {
    await checkHeld(store, held)
    return readHeld(store)
  })
  return held.body.devices.map((device) => (!device.seen && device.identifier !== self && leaving.has(device.identifier) ? revoked(device, read.get(device.identifier) ?? { max: 0, gaps: [] }) : device))
}

/**
 * Has `storage` put in force the keyring that comes after `held` without `devices`, under a new vault key. To be done once `storage` refuses them and the journal is read
 * to its end: what was read of them is the last that counts. True when the keyring is to be followed again, whether this one was taken or another came first; this browser takes
 * its own from there as well, wherever it is stopped. False when none of them has a place any more. This browser does not take itself out.
 */
export async function removeDevices(storage: Pick<VaultStorage, 'swapKeyring'>, own: OwnDevice, held: Keyring, devices: ReadonlySet<Identifier>): Promise<boolean> {
  if (devices.size === 0) return false
  const { identifier: self, reader, signer } = own
  if (!held.body.devices.some(({ identifier, seen }) => !seen && identifier !== self && devices.has(identifier))) {
    await settleRemovals(devices)
    return false
  }
  const publicKey = held.signingKeyOf(self)
  if (!publicKey) throw new RefusedBytes('author')
  const next = await devicesWithout(own, held, devices)
  const sealed = await nextKeyring(held, { ...signer, identifier: self, publicKey }, next)
  // As every device will: one that they refuse would shut them all out.
  const opened = await held.openNext(sealed, reader)
  opened?.close()
  await storage.swapKeyring(held.version, sealed, held.hash)
  return true
}
