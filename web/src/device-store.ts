import { createDeviceKeys, type DeviceKeys } from './crypto/device-keys.ts'
import { deviceSigner, type Signer } from './crypto/ed25519.ts'
import type { Identifier } from './crypto/identifier.ts'
import { areEqual, Keyring, type KeptKeyring, type KeyringReader } from './crypto/keyring.ts'
import { deviceRecipient } from './crypto/x25519.ts'
import { alone, done, inTransaction, type Stores } from './database.ts'
import { createStateKey, keepStateKey } from './shared-state.ts'

const keysName = 'keys'
const keyringsName = 'keyrings'

/** Every keyring that this device accepted, the last one in force: only those of before tell where another branch left this one. */
export type KeptKeyrings = { device: Identifier; vault: Identifier; versions: KeptKeyring[] }

/** The keys this browser keeps, or null when it has none: never enrolled, or its data was cleared. */
export async function readDeviceKeys(): Promise<DeviceKeys | null> {
  return (await inTransaction('readonly', ['device'], (store) => done<DeviceKeys | undefined>(store('device').get(keysName)))) ?? null
}

/**
 * The keys this device enrols with, created the first time. They are on the disk before anyone hears of them. Fails when the browser
 * refuses to keep them: a device known to the others but gone at the next visit would be worse.
 */
export async function enrolDeviceKeys(): Promise<DeviceKeys> {
  const created = await createDeviceKeys()
  return inTransaction('readwrite', ['device'], async (store) => {
    // Those already here win, even those another tab has just kept: the others may know them.
    const kept = await done<DeviceKeys | undefined>(store('device').get(keysName))
    if (!kept) await done(store('device').add(created, keysName))
    return kept ?? created
  })
}

/**
 * Keeps the keyring that this device, `device` in it, starts from. The vault key stays in memory: what is written is as sealed as it came. Fails when
 * another one is kept, which another tab may have accepted: `takeKeyrings` alone goes on from it. Fails too when the keys of this device are gone: another
 * tab left the vault meanwhile.
 */
export async function keepKeyring(device: Identifier, keyring: Keyring): Promise<void> {
  const stateKey = await createStateKey()
  await inTransaction('readwrite', ['device'], async (store) => {
    if ((await done(store('device').count(keysName))) === 0) throw new Error('the keys of this device are gone')
    await keepStateKey(store, stateKey)
    const kept = await readKeyrings(store)
    if (!kept) await done(store('device').put({ device, vault: keyring.vault, versions: [asKept(keyring)] } satisfies KeptKeyrings, keyringsName))
    else if (kept.device !== device || !areEqual(lastOf(kept).hash, keyring.hash)) throw new KeyringMoved()
  })
}

/** The keyring kept is not the one that was counted on: another tab accepted one meanwhile. Nothing was written. */
export class KeyringMoved extends Error {
  override readonly name = 'KeyringMoved'

  constructor() {
    super('another keyring is kept')
  }
}

/** Keeps `taken`, that `followKeyring` gave, after `held`: all of it or none. `takeBranch` is for those that follow from an earlier one. */
export const takeKeyrings = (held: Keyring, taken: Keyring[]): Promise<void> =>
  alone(() => inTransaction('readwrite', ['device'], (store) => replaceKeyrings(store, held, held.version, taken)))

/**
 * Puts `taken` in the place of what this device accepted after the version `common`, up to `held`, in the transaction of `store`. Fails when `held` is not
 * the last one kept any more, or when `taken` does not follow from the common one.
 */
export async function replaceKeyrings(store: Stores, held: Keyring, common: number, taken: Keyring[]): Promise<void> {
  const kept = await checkHeld(store, held)
  const versions = kept.versions.filter(({ version }) => version <= common)
  if (versions.length === 0 || taken.length === 0) throw new KeyringMoved()
  for (const keyring of taken) {
    const before = versions.at(-1)!
    if (keyring.vault !== held.vault || keyring.version !== before.version + 1 || !areEqual(keyring.previousHash, before.hash)) throw new KeyringMoved()
    versions.push(asKept(keyring))
  }
  await done(store('device').put({ ...kept, versions } satisfies KeptKeyrings, keyringsName))
}

/** Fails unless `held` is the last keyring kept: what is written under another one would be read by nobody. */
export async function checkHeld(store: Stores, held: Keyring): Promise<KeptKeyrings> {
  const kept = await readKeyrings(store)
  if (!kept || kept.vault !== held.vault || !areEqual(lastOf(kept).hash, held.hash)) throw new KeyringMoved()
  return kept
}

/** Every keyring this device accepted, the first one first, for `followKeyring`; none when it is of no vault. */
export async function keptKeyrings(): Promise<KeptKeyring[]> {
  return (await inTransaction('readonly', ['device'], readKeyrings))?.versions ?? []
}

/** This device in its vault: who it is there, what opens its envelopes and what signs what it writes. */
export type OwnDevice = { identifier: Identifier; reader: KeyringReader; signer: Signer; keyring: Keyring }

/** The keyring of this device, opened again with its own key at each load; null when none was kept. The caller closes it. */
export const openKeptKeyring = async (): Promise<Keyring | null> => (await openOwnDevice())?.keyring ?? null

/** As `openKeptKeyring`, with what this device reads and writes under it. */
export async function openOwnDevice(): Promise<OwnDevice | null> {
  const [kept, keys] = await inTransaction('readonly', ['device'], async (store) => [await readKeyrings(store), await done<DeviceKeys | undefined>(store('device').get(keysName))] as const)
  if (!kept) return null
  if (!keys) throw new Error('a keyring is kept without the keys that open it')
  const { bytes, hash } = lastOf(kept)
  const reader = { identifier: kept.device, recipient: await deviceRecipient(keys.sealing) }
  return { identifier: kept.device, reader, signer: deviceSigner(keys.signing.privateKey), keyring: await Keyring.reopen(bytes, hash, kept.vault, reader) }
}

const asKept = ({ version, bytes, hash }: Keyring): KeptKeyring => ({ version, bytes, hash })
const lastOf = ({ versions }: KeptKeyrings): KeptKeyring => versions.at(-1)!
const readKeyrings = (store: Stores): Promise<KeptKeyrings | undefined> => done(store('device').get(keyringsName))
