import { hex, type Bytes } from './crypto/bytes.ts'
import { createDeviceKeys, type DeviceKeys } from './crypto/device-keys.ts'
import type { Identifier } from './crypto/identifier.ts'
import { Keyring } from './crypto/keyring.ts'
import { deviceRecipient } from './crypto/x25519.ts'

// IndexedDB keeps a key as the browser holds it, without giving its bytes; localStorage could only take bytes.
const databaseName = 'qorvel'
const storeName = 'device'
const keysName = 'keys'
const keyringName = 'keyring'

/** The keyring as the storage gave it, whose key only this device opens, and the hash by which this device knows it again. */
type KeptKeyring = { device: Identifier; vault: Identifier; version: number; bytes: Bytes; hash: Bytes }

/** The keys this browser keeps, or null when it has none: never enrolled, or its data was cleared. */
export async function readDeviceKeys(): Promise<DeviceKeys | null> {
  return (await inStore('readonly', (store) => store.get(keysName))) ?? null
}

/**
 * The keys this device enrols with, created the first time. They are on the disk before anyone hears of them. Fails when the browser
 * refuses to keep them: a device known to the others but gone at the next visit would be worse.
 */
export async function enrolDeviceKeys(): Promise<DeviceKeys> {
  const created = await createDeviceKeys()
  let keys = created
  await inStore('readwrite', (store) => {
    const request = store.get(keysName)
    // Those already here win, even those another tab has just kept: the others may know them.
    request.onsuccess = () => {
      if (request.result) keys = request.result
      else store.add(created, keysName)
    }
    return request
  })
  return keys
}

/**
 * Keeps `keyring`, that this device, `device` in it, has just accepted. The vault key stays in memory: what is written is as sealed as it
 * came. Fails when it would take the place of that of another vault, of a later one or of another of its version, which another tab may have
 * accepted.
 */
export async function keepKeyring(device: Identifier, { vault, version, bytes, hash }: Keyring): Promise<void> {
  let isKept = false
  await inStore('readwrite', (store) => {
    const request: IDBRequest<KeptKeyring | undefined> = store.get(keyringName)
    request.onsuccess = () => {
      const last = request.result
      isKept = !last || (last.vault === vault && (last.version < version || hex(last.hash) === hex(hash)))
      if (isKept) store.put({ device, vault, version, bytes, hash } satisfies KeptKeyring, keyringName)
    }
    return request
  })
  if (!isKept) throw new Error('another keyring is kept')
}

/** The keyring of this device, opened again with its own key at each load; null when none was kept. The caller closes it. */
export async function openKeptKeyring(): Promise<Keyring | null> {
  const kept: KeptKeyring | undefined = await inStore('readonly', (store) => store.get(keyringName))
  const keys = await readDeviceKeys()
  if (!kept || !keys) return null
  return Keyring.reopen(kept.bytes, kept.hash, kept.vault, { identifier: kept.device, recipient: await deviceRecipient(keys.sealing) })
}

/** Runs one transaction and gives the result of `act` once everything is written. */
async function inStore<Result>(mode: IDBTransactionMode, act: (store: IDBObjectStore) => IDBRequest<Result>): Promise<Result> {
  const database = await openDatabase()
  try {
    return await new Promise((resolve, reject) => {
      const transaction = database.transaction(storeName, mode, { durability: 'strict' })
      const request = act(transaction.objectStore(storeName))
      transaction.oncomplete = () => resolve(request.result)
      transaction.onabort = () => reject(transaction.error)
    })
  } finally {
    database.close()
  }
}

function openDatabase(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(databaseName, 1)
    request.onupgradeneeded = () => request.result.createObjectStore(storeName)
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })
}
