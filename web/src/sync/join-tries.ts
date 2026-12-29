import type { Bytes } from '../crypto/bytes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { areEqual, type Keyring } from '../crypto/keyring.ts'
import { done, inTransaction, type Stores } from '../database.ts'
import { isOfNames, type Confirmed } from '../devices/confirmed.ts'

const triesName = 'joinTries'
const leavingName = 'joinLeaving'

/**
 * The identifiers under which this browser asked for a place, until it has one, each with the public key by which it signed then. A vault may have taken in one whose try
 * was cut. The identifier alone says nothing: another browser that started from a copy of the same data may have a place under it, with keys of its own.
 */
export type Tries = ReadonlyMap<Identifier, Bytes>

export const readTries = async (store: Stores): Promise<Tries> => (await done<Tries | undefined>(store('device').get(triesName))) ?? new Map()

/** Keeps one before anyone hears of it, and gives those of before. */
export const addTry = (identifier: Identifier, signingKey: Bytes): Promise<Tries> =>
  inTransaction('readwrite', ['device'], async (store) => {
    const former = await readTries(store)
    await done(store('device').put(new Map([...former, [identifier, signingKey]]), triesName))
    return former
  })

/**
 * What the user said of the devices `shown` of `vault` by the last of these tries: those of `leaving` were to lose their place, and the storage may refuse them already, though they have it
 * still. `confirmed` are those that were kept by the answer to a question about them alone. `along` are those of `leaving` that nothing was said of.
 */
export type PlacesChosen = { vault: Identifier; shown: ReadonlySet<Identifier>; leaving: ReadonlySet<Identifier>; confirmed?: Confirmed; along?: ReadonlySet<Identifier> }

/** Null when there is none that can be read, and without the parts of it that cannot. */
export async function choiceIn(store: Stores): Promise<PlacesChosen | null> {
  const kept = await done<PlacesChosen | undefined>(store('device').get(leavingName))
  if (!kept || !isOfNames(kept.leaving)) return null
  const { vault, shown, leaving, confirmed, along } = kept
  return { vault, leaving, shown: isOfNames(shown) ? shown : new Set(), ...(isOfNames(confirmed) && { confirmed }), ...(isOfNames(along) && { along }) }
}
export const formerChoice = (): Promise<PlacesChosen | null> => inTransaction('readonly', ['device'], choiceIn)

export const noteChosenIn = async (store: Stores, chosen: PlacesChosen): Promise<void> => void (await done(store('device').put(chosen, leavingName)))
export const forgetChoice = (store: Stores): Promise<void> => done(store('device').delete(leavingName))

/** To be called in the transaction that keeps the keyring in which this device has its place. */
export async function forgetTries(store: Stores): Promise<void> {
  await done(store('device').delete(triesName))
  await forgetChoice(store)
}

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
