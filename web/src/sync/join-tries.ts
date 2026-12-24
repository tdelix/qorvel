import type { Bytes } from '../crypto/bytes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { areEqual, type Keyring } from '../crypto/keyring.ts'
import { done, inTransaction, type Stores } from '../database.ts'

const triesName = 'joinTries'

/**
 * The identifiers under which this browser asked for a place, until it has one, each with the public key by which it signed then. A vault may have taken in one whose try
 * was cut. The identifier alone says nothing: another browser that started from a copy of the same data may have a place under it, with keys of its own.
 */
export type Tries = ReadonlyMap<Identifier, Bytes>

/** Keeps one before anyone hears of it, and gives those of before. */
export const addTry = (identifier: Identifier, signingKey: Bytes): Promise<Tries> =>
  inTransaction('readwrite', ['device'], async (store) => {
    const former = (await done<Tries | undefined>(store('device').get(triesName))) ?? new Map()
    await done(store('device').put(new Map([...former, [identifier, signingKey]]), triesName))
    return former
  })

/** To be called in the transaction that keeps the keyring in which this device has its place. */
export const forgetTries = (store: Stores): Promise<undefined> => done(store('device').delete(triesName))

/** Those of `tries` that have a place in `keyring`, under the key that this browser had then. */
export const leftIn = ({ body }: Keyring, tries: Tries): Set<Identifier> =>
  new Set(
    body.devices.flatMap(({ identifier, signingKey, seen }) => {
      const own = tries.get(identifier)
      return !seen && own && areEqual(own, signingKey) ? [identifier] : []
    }),
  )

/** Has one tab at a time join a vault, by whichever way: another one would put its keys in the place of those just shown. Null when another holds it. It goes with the page. */
export const holdAlone = (): Promise<(() => void) | null> =>
  new Promise((resolve, reject) => {
    const act = (lock: Lock | null) => (lock ? new Promise<void>((release) => resolve(release)) : resolve(null))
    navigator.locks.request('qorvel-pairing', { ifAvailable: true }, act).catch(reject)
  })
