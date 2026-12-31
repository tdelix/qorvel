import { hex } from '../../src/crypto/bytes.ts'
import { publicKeyBytes, type DeviceKeys } from '../../src/crypto/device-keys.ts'
import { deviceSigner, ed25519PublicKey, ed25519Verify } from '../../src/crypto/ed25519.ts'
import { openEnvelope, sealEnvelope, type EnvelopePurpose } from '../../src/crypto/envelope.ts'
import { deviceRecipient, x25519PublicKey } from '../../src/crypto/x25519.ts'
import { recoveryIdentifier } from '../../src/crypto/identifier.ts'
import { Keyring } from '../../src/crypto/keyring.ts'
import { RecoveryKeys } from '../../src/crypto/recovery-keys.ts'
import { enrolDeviceKeys, keepKeyring, keptKeyrings, openKeptKeyring, openKeptToken, readDeviceKeys, replaceKeyrings } from '../../src/device-store.ts'
import { inTransaction } from '../../src/database.ts'
import { asDeviceKey, bytes, group, identifier, secret } from '../crypto/assert.ts'

const purpose: EnvelopePurpose = { use: 'vaultKeyToDevice', vault: identifier('01'.repeat(16)), epoch: 1, device: identifier('02'.repeat(16)) }
const publicKeys = async ({ sealing, signing }: DeviceKeys) => [hex(await publicKeyBytes(sealing)), hex(await publicKeyBytes(signing))]
const kept = async () => (await readDeviceKeys())!

// The device of the vectors that is there from their first version on. Its private keys are known: the browser is given them as its own.
const life = group('keyring')
const vault = identifier(life[0]!.vault)
const tv = life[0]!.readers.find(({ id }) => id !== recoveryIdentifier)!
const device = identifier(tv.id)

/** What the storage gave this device. */
const token = '5c'.repeat(32)

/** What this device accepts, version after version, up to `version`. */
async function accepted(version: number): Promise<Keyring> {
  let held = await Keyring.openWithWords(bytes(life[0]!.sealed), vault, new RecoveryKeys(secret(life[0]!.words)))
  const recipient = await deviceRecipient((await kept()).sealing)
  for (const case_ of life.slice(1, version)) held = (await held.openNext(bytes(case_.sealed), { identifier: device, recipient }))!
  return held
}

/** Every string and byte array this origin keeps, a key of the browser being only named. */
async function everythingKept(): Promise<string[]> {
  const found = [...Object.entries(localStorage), ...Object.entries(sessionStorage)].flat()
  const walk = (value: unknown): void => {
    if (value instanceof CryptoKey) found.push(`${value.type} ${value.algorithm.name} key, ${value.extractable ? '' : 'not '}extractable`)
    else if (value instanceof Uint8Array || value instanceof ArrayBuffer) found.push(hex(new Uint8Array(value)))
    else if (typeof value === 'object' && value !== null) Object.values(value).forEach(walk)
    else found.push(String(value))
  }
  const result = <Result>(request: IDBRequest<Result>) =>
    new Promise<Result>((resolve, reject) => {
      request.onsuccess = () => resolve(request.result)
      request.onerror = () => reject(request.error)
    })
  for (const { name } of await indexedDB.databases()) {
    const database = await result(indexedDB.open(name!))
    for (const store of database.objectStoreNames) walk(await result(database.transaction(store).objectStore(store).getAll()))
    database.close()
  }
  return found
}

const replace = (held: Keyring, common: number, taken: Keyring[]) => inTransaction('readwrite', ['device'], (store) => replaceKeyrings(store, held, common, taken))

/** Goes past the store, as nothing of the site does. */
async function changeKept(name: string, change: ((kept: unknown) => void) | null): Promise<void> {
  const done = <Result>(request: IDBRequest<Result>) => new Promise<Result>((resolve, reject) => Object.assign(request, { onsuccess: () => resolve(request.result), onerror: () => reject(request.error) }))
  const database = await done(indexedDB.open('qorvel'))
  const store = database.transaction('device', 'readwrite').objectStore('device')
  const kept: unknown = await done(store.get(name))
  change?.(kept)
  if (change) await done(store.put(kept, name))
  else await done(store.delete(name))
  database.close()
}

const actions = {
  /** Enrols as the device of the vectors. */
  enrolKnown: async () => {
    const seed = life.find(({ signer }) => signer === tv.id)!.signerSeed
    const known = {
      X25519: await asDeviceKey('X25519', bytes(tv.x25519Private), x25519PublicKey(secret(tv.x25519Private)).slice()),
      Ed25519: await asDeviceKey('Ed25519', bytes(seed), ed25519PublicKey(secret(seed)).slice()),
    }
    const generate = crypto.subtle.generateKey
    crypto.subtle.generateKey = (async ({ name }: { name: keyof typeof known }) => known[name]) as never
    await enrolDeviceKeys()
    crypto.subtle.generateKey = generate
  },
  keep: async (version: number) => keepKeyring(device, [await accepted(version)], secret(token)),
  keepAs: async (other: string) => keepKeyring(identifier(other), [await accepted(1)], secret(token)),
  /** Keeps several at once, with a token of its own. */
  keepAll: async (versions: number[], token: string) => keepKeyring(device, await Promise.all(versions.map(accepted)), secret(token)),
  /** The token kept, and whose it is. */
  token: async () => {
    const kept = await openKeptToken()
    return kept && { device: kept.device, vault: kept.vault, token: kept.token.read(hex) }
  },
  /** Has the page end within the transaction that keeps a vault, once it asked for `count` writings. */
  keepCutAt: async (count: number) => {
    const taken = [await accepted(1)]
    const put = IDBObjectStore.prototype.put
    let left = count
    let isCut = false
    IDBObjectStore.prototype.put = function (this: IDBObjectStore, ...given: Parameters<typeof put>) {
      if (--left === 0) {
        isCut = true
        this.transaction.abort()
      }
      return put.apply(this, given)
    }
    await keepKeyring(device, taken, secret(token)).catch(() => {})
    IDBObjectStore.prototype.put = put
    return isCut
  },
  /** Puts the token of the vault under another name of device. */
  moveToken: () => changeKept('keyrings', (kept) => ((kept as { device: string }).device = '01'.repeat(16))),
  loseToken: () => changeKept('token', null),
  /** Has the versions after `common` up to `last` take the place of those kept up to `held`. */
  take: async (held: number, common: number, last: number) => replace(await accepted(held), common, await Promise.all(Array.from({ length: last - common }, (_, index) => accepted(common + index + 1)))),
  /** As `take`, with something that no reading gives. */
  takeAnother: async (changes: { version?: number; vault?: string; previousHash?: number[] }) => {
    const [held, next] = [await accepted(1), await accepted(2)]
    const { previousHash, ...rest } = changes
    await replace(held, 1, [{ ...next, ...rest, ...(previousHash && { previousHash: Uint8Array.from(previousHash) }) } as Keyring])
  },
  /** Has another keyring of the version `common + 1` take the place of what follows `common`. */
  takeBranch: async (held: number, common: number) => {
    const next = await accepted(common + 1)
    await replace(await accepted(held), common, [{ ...next, hash: new Uint8Array(32).fill(7) } as Keyring])
  },
  kept: async () => (await keptKeyrings()).map(({ version, hash }) => [version, hex(hash)] as const),
  /** Changes one byte of the last keyring on the disk. */
  spoil: () => changeKept('keyrings', (kept) => ((kept as { versions: { bytes: Uint8Array }[] }).versions.at(-1)!.bytes[100]! ^= 1)),
  loseKeys: () => changeKept('keys', null),
  vaultKey: async () => {
    const keyring = await openKeptKeyring()
    return keyring && { version: keyring.version, key: keyring.vaultKey.read(hex) }
  },
  everythingKept,
  enrol: async () => publicKeys(await enrolDeviceKeys()),
  enrolTwice: async () => Promise.all([enrolDeviceKeys().then(publicKeys), enrolDeviceKeys().then(publicKeys)]),
  read: async () => {
    const keys = await readDeviceKeys()
    return keys && publicKeys(keys)
  },
  seal: async (key: string) => hex(await sealEnvelope(secret(key), await publicKeyBytes((await kept()).sealing), purpose)),
  open: async (envelope: string) => (await openEnvelope(bytes(envelope), await deviceRecipient((await kept()).sealing), purpose)).read(hex),
  signs: async () => {
    const { signing } = await kept()
    const message = new Uint8Array([1, 2, 3])
    return ed25519Verify(await publicKeyBytes(signing), message, await deviceSigner(signing.privateKey).sign(message))
  },
  /** What the browser answers when asked for each private key it kept. */
  takeOut: async () => {
    const { sealing, signing } = await kept()
    return Promise.all([sealing, signing].map(({ privateKey }) => crypto.subtle.exportKey('pkcs8', privateKey).then(() => 'given', (error: Error) => error.name)))
  },
}

export type Actions = typeof actions
Object.assign(window, { actions })
