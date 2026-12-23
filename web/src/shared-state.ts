import { concat, randomBytes, type Bytes } from './crypto/bytes.ts'
import { done, type Stores } from './database.ts'
import { emptyOverlay, FieldWrite, SetAddition, type Overlay } from './shared/shared.mjs'

const stateName = 'state'
const keyName = 'stateKey'
const nonceBytes = 12

/** Seals the state here. The browser uses it and gives it to nobody: what the disk holds is of no use without this browser, as for the keyring. */
export const createStateKey = (): Promise<CryptoKey> => crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt'])

/** Everything the household did, merged, as the disk has it. */
export type KeptState = { key: CryptoKey; sealed: Bytes | undefined }

/** Null when this browser is of no vault. */
export async function readKeptState(store: Stores): Promise<KeptState | null> {
  const key = await done<CryptoKey | undefined>(store('device').get(keyName))
  return key ? { key, sealed: await done<Bytes | undefined>(store('device').get(stateName)) } : null
}

/** Keeps `key`, unless there is one. */
export async function keepStateKey(store: Stores, key: CryptoKey): Promise<void> {
  if ((await done(store('device').count(keyName))) === 0) await done(store('device').add(key, keyName))
}

export const keepState = async (store: Stores, sealed: Bytes): Promise<void> => void (await done(store('device').put(sealed, stateName)))

type Written = { writes: [string, string, FieldWrite['value'], string][]; additions: [string, string, string, number | null][] }

/** A transaction does not wait for the encryption: it is to be done before. */
export async function sealState({ writes, additions }: Overlay, key: CryptoKey): Promise<Bytes> {
  const written: Written = {
    writes: writes.map(({ record, field, value, clock }) => [record, field, value, clock]),
    additions: additions.map(({ record, element, tag, removedAt }) => [record, element, tag, removedAt ?? null]),
  }
  const nonce = randomBytes(nonceBytes)
  return concat(nonce, new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv: nonce }, key, new TextEncoder().encode(JSON.stringify(written)))))
}

export async function openState({ key, sealed }: KeptState): Promise<Overlay> {
  if (!sealed) return emptyOverlay()
  const written = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: sealed.slice(0, nonceBytes) }, key, sealed.slice(nonceBytes))
  const { writes, additions } = JSON.parse(new TextDecoder().decode(written)) as Written
  return emptyOverlay().mergedWith(
    writes.map((each) => new FieldWrite(...each)),
    additions.map((each) => new SetAddition(...each)),
  )
}
