import { createDeviceKeys, publicKeyBytes, type DeviceKeys } from './crypto/device-keys.ts'
import { deviceSigner, type Signer } from './crypto/ed25519.ts'
import type { Identifier } from './crypto/identifier.ts'
import { areEqual, Keyring, type KeptKeyring, type KeyringReader } from './crypto/keyring.ts'
import type { Secret } from './crypto/secret.ts'
import { deviceRecipient } from './crypto/x25519.ts'
import { alone, done, inTransaction, type Stores } from './database.ts'
import { keepToken, openToken, readToken, sealToken, type TokenOwner } from './device-token.ts'
import { createStateKey, keepStateKey } from './shared-state.ts'

const keysName = 'keys'
const nextKeysName = 'nextKeys'
const keyringsName = 'keyrings'

/** Every keyring that this device accepted, the last one in force: only those of before tell where another branch left this one. */
export type KeptKeyrings = { device: Identifier; vault: Identifier; versions: KeptKeyring[] }

/** The keys this browser keeps, or null when it has none: never enrolled, or its data was cleared. */
export async function readDeviceKeys(): Promise<DeviceKeys | null> {
  return (await inTransaction('readonly', ['device'], (store) => done<DeviceKeys | undefined>(store('device').get(keysName)))) ?? null
}

/**
 * The keys this device enrols with, new ones each time until it keeps a keyring: the others may have let in those of an enrolment that was cut, and let no key in twice.
 * They are on the disk before anyone hears of them. Fails when the browser refuses to keep them: a device known to the others but gone at the next visit would be worse.
 */
export const enrolDeviceKeys = (): Promise<DeviceKeys> =>
  alone(async () => {
    const created = await createDeviceKeys()
    return inTransaction('readwrite', ['device'], async (store) => {
      const kept = await done<DeviceKeys | undefined>(store('device').get(keysName))
      if (kept && (await readKeyrings(store))) return kept
      await done(store('device').put(created, keysName))
      return created
    })
  })

/** New keys, for a place that this browser is still to take, beside those that it may have: on the disk before anyone hears of them, as those of `enrolDeviceKeys`. */
export async function drawNextKeys(): Promise<DeviceKeys> {
  const created = await createDeviceKeys()
  await inTransaction('readwrite', ['device'], (store) => done(store('device').put(created, nextKeysName)))
  return created
}

/** Has this browser be `device`, which `keys` sign for, from `taken` on, whatever it was before. To be called in the transaction that gives the former place up. */
export async function replaceDevice(store: Stores, device: Identifier, keys: DeviceKeys, taken: Keyring[]): Promise<void> {
  await done(store('device').put(keys, keysName))
  await done(store('device').delete(nextKeysName))
  await done(store('device').put({ device, vault: taken.at(-1)!.vault, versions: taken.map(asKept) } satisfies KeptKeyrings, keyringsName))
}

/**
 * Makes this browser the device `device` of a vault: keeps the keyrings that it starts from, the last one in force, and with them the token that the storage gave it, which
 * the caller closes. The vault key stays in memory: what is written is as sealed as it came. Fails when another vault is kept, which another tab may have joined: `takeKeyrings`
 * alone goes on from it. Fails too when the keys of this device are gone, another tab having left the vault meanwhile, or when they are not those that the last one
 * has for it, another tab having enrolled since.
 */
export const keepKeyring = (device: Identifier, taken: Keyring[], token: Secret, alongside: (store: Stores, keyring: Keyring) => Promise<void> = async () => {}): Promise<void> =>
  alone(async () => {
    const keyring = taken.at(-1)
    if (!keyring || !taken.every((one, index) => index === 0 || follows(one, taken[index - 1]!, keyring.vault))) throw new KeyringMoved()
    const [stateKey, keys, sealed] = [await createStateKey(), await readDeviceKeys(), await sealToken(token, { device, vault: keyring.vault })]
    const known = keyring.body.devices.find(({ identifier }) => identifier === device)
    const isOurs = keys !== null && known !== undefined && areEqual(await publicKeyBytes(keys.sealing), known.sealingKey) && areEqual(await publicKeyBytes(keys.signing), known.signingKey)
    await inTransaction('readwrite', ['device'], async (store) => {
      if ((await done(store('device').count(keysName))) === 0) throw new Error('the keys of this device are gone')
      const kept = await readKeyrings(store)
      if (kept) {
        if (kept.device !== device || !areEqual(lastOf(kept).hash, keyring.hash)) throw new KeyringMoved()
        return
      }
      if (!isOurs) throw new Error('the keys of this device are others')
      await keepStateKey(store, stateKey)
      await keepToken(store, sealed)
      await done(store('device').put({ device, vault: keyring.vault, versions: taken.map(asKept) } satisfies KeptKeyrings, keyringsName))
      await alongside(store, keyring)
    })
  })

const follows = (next: Keyring, { version, hash }: KeptKeyring, vault: Identifier): boolean => next.vault === vault && next.version === version + 1 && areEqual(next.previousHash, hash)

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
    if (!follows(keyring, versions.at(-1)!, held.vault)) throw new KeyringMoved()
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

/** The place of this browser as `store` is read, null when it is of no vault. */
export const placeHere = async (store: Stores): Promise<Pick<KeptKeyrings, 'device' | 'vault'> | null> => (await readKeyrings(store)) ?? null

/** The vault that this browser is of as `store` is read, null when it is of none. */
export const vaultHere = async (store: Stores): Promise<Identifier | null> => (await placeHere(store))?.vault ?? null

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

/** Who this device is for its storage, with the token that it asks with, opened again at each load; null when it has none. The caller closes the token. */
export async function openKeptToken(): Promise<(TokenOwner & { token: Secret }) | null> {
  const [kept, sealed] = await inTransaction('readonly', ['device'], async (store) => [await readKeyrings(store), await readToken(store)] as const)
  if (!kept || !sealed) return null
  const { device, vault } = kept
  return { device, vault, token: await openToken(sealed, { device, vault }) }
}

const asKept = ({ version, bytes, hash }: Keyring): KeptKeyring => ({ version, bytes, hash })
const lastOf = ({ versions }: KeptKeyrings): KeptKeyring => versions.at(-1)!
const readKeyrings = (store: Stores): Promise<KeptKeyrings | undefined> => done(store('device').get(keyringsName))
