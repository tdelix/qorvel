import { randomBytes, type Bytes } from './bytes.ts'
import type { Signer } from './ed25519.ts'
import { identifierOf, recoveryIdentifier, type Identifier } from './identifier.ts'
import type { Keyring } from './keyring.ts'
import { RefusedBytes } from './refused.ts'
import type { Secret } from './secret.ts'
import { asInteger, type JsonObject } from './signed-json.ts'
import { openSigned, sealSigned, signedEpoch, signedIdentifier, type PublicKeyOf, type SignedPlace } from './signed.ts'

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

/** The name the storage knows `entry` by. */
export const entryIdentifier = signedIdentifier

/** As `openSigned`. */
export function openEntry(entry: Uint8Array, vault: Identifier, vaultKey: Secret, publicKeyOf: PublicKeyOf): JournalEntry {
  const { place, author, content, body } = openSigned(entry, label, vault, vaultKey, publicKeyOf, readContent)
  return { identifier: place.identifier, epoch: place.epoch, author, ...content, body }
}

/**
 * Seals again under the vault key of `keyring` an entry of `author`, this device, that was sealed under a former one and never sent: whoever gave
 * that key up does not want it to open what is sent from then on. The signed bytes are the same, number included, so that whoever has both
 * takes them for one. `held` opens it: it is another than `keyring` when the entry is of a branch that lost, whose keys the one that won does not have.
 */
export async function sealEntryAgain(entry: Uint8Array, keyring: Keyring, author: Signer, held = keyring): Promise<Bytes> {
  const { vault, epoch } = keyring
  const former = held.vaultKeyOf(entryEpoch(entry))
  if (!former) throw new RefusedBytes('epoch')
  try {
    const { body } = openEntry(entry, vault, former, (name) => held.signingKeyOf(name))
    const again = await sealEntry(body, { vault, identifier: identifierOf(randomBytes(16)), epoch }, keyring.vaultKey, author)
    // An entry of someone else, signed by this device, would be refused by all: better here.
    openEntry(again, vault, keyring.vaultKey, (name) => keyring.signingKeyOf(name))
    return again
  } finally {
    former.close()
  }
}

function readContent({ counter: written, records }: JsonObject): Pick<JournalEntry, 'counter' | 'records'> | null {
  const counter = asInteger(written)
  return counter && Array.isArray(records) ? { counter, records } : null
}
