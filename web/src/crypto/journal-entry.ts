import type { Bytes } from './bytes.ts'
import type { Signer } from './ed25519.ts'
import { recoveryIdentifier, type Identifier } from './identifier.ts'
import type { Secret } from './secret.ts'
import { asInteger, type JsonObject } from './signed-json.ts'
import { openSigned, sealSigned, signedEpoch, type PublicKeyOf, type SignedPlace } from './signed.ts'

const label = 'qorvel/v1/rec'

/** An entry of the journal, read and proved to come from `author`, who numbers its entries from 1 without a gap. */
export type JournalEntry = {
  identifier: Identifier
  epoch: number
  author: Identifier
  counter: number
  /** For `readRecords`. */
  records: unknown[]
  /** The bytes that were signed. They tell an entry sent twice from another one under the same counter. */
  body: Bytes
}

/** What an author signs and `sealEntry` encrypts. */
export function entryBody(author: Identifier, counter: number, records: unknown[]): Bytes {
  if (author === recoveryIdentifier) throw new RangeError('this identifier is not that of a device')
  if (!Number.isSafeInteger(counter) || counter < 1) throw new RangeError(`no entry has the number ${counter}`)
  return new TextEncoder().encode(JSON.stringify({ author, counter, records }))
}

/** As `sealSigned`, of the `body` of an entry. */
export const sealEntry = (body: Uint8Array, place: SignedPlace, vaultKey: Secret, author: Signer, nonce?: Uint8Array): Promise<Bytes> =>
  sealSigned(body, label, place, vaultKey, author, nonce)

/** The epoch that `entry` says it is of, to find its vault key. Nothing vouches for it before `openEntry`. */
export const entryEpoch = signedEpoch

/** As `openSigned`. */
export function openEntry(entry: Uint8Array, vault: Identifier, vaultKey: Secret, publicKeyOf: PublicKeyOf): JournalEntry {
  const { place, author, content, body } = openSigned(entry, label, vault, vaultKey, publicKeyOf, readContent)
  return { identifier: place.identifier, epoch: place.epoch, author, ...content, body }
}

function readContent({ counter: written, records }: JsonObject): Pick<JournalEntry, 'counter' | 'records'> | null {
  const counter = asInteger(written)
  return counter && Array.isArray(records) ? { counter, records } : null
}
