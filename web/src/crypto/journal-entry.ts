import { aeadOpen, aeadSeal, nonceBytes, tagBytes } from './aead.ts'
import { ascii, concat, randomBytes, readU32, u32, type Bytes } from './bytes.ts'
import { ed25519Verify, signatureBytes, type Signer } from './ed25519.ts'
import { identifierBytes, identifierOf, parseIdentifier, recoveryIdentifier, type Identifier } from './identifier.ts'
import { entryTiers, pad, unpad } from './padding.ts'
import { RefusedBytes } from './refused.ts'
import type { Secret } from './secret.ts'
import { asInteger, signedJson } from './signed-json.ts'

const version = 1
const epochAt = 1
const identifierAt = 5
const nonceAt = 21
const sealedAt = nonceAt + nonceBytes

/** Where an entry stands. Its author and its storage bind it there: it is read nowhere else. */
export type EntryPlace = { vault: Identifier; identifier: Identifier; epoch: number }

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

const associatedData = ({ vault, identifier, epoch }: EntryPlace): Bytes => concat(ascii('qorvel/v1/rec'), identifierBytes(vault), identifierBytes(identifier), u32(epoch))

/** What an author signs and `sealEntry` encrypts. */
export function entryBody(author: Identifier, counter: number, records: unknown[]): Bytes {
  if (author === recoveryIdentifier) throw new RangeError('this identifier is not that of a device')
  if (!Number.isSafeInteger(counter) || counter < 1) throw new RangeError(`no entry has the number ${counter}`)
  return new TextEncoder().encode(JSON.stringify({ author, counter, records }))
}

/** Signs `body`, pads it and encrypts it under `vaultKey`, the key of the epoch of `place`. Only a test gives the nonce. */
export async function sealEntry(body: Uint8Array, place: EntryPlace, vaultKey: Secret, author: Signer, nonce: Uint8Array = randomBytes(nonceBytes)): Promise<Bytes> {
  const ad = associatedData(place)
  const padded = pad(concat(await author.sign(concat(ad, body)), body), entryTiers)
  return concat(Uint8Array.of(version), u32(place.epoch), identifierBytes(place.identifier), nonce, aeadSeal(vaultKey, nonce, ad, padded))
}

/** The epoch that `entry` says it is of, to find its vault key. Nothing vouches for it before `openEntry`. */
export function entryEpoch(entry: Uint8Array): number {
  checkLayout(entry)
  return readU32(entry, epochAt)
}

/**
 * Decrypts `entry` with `vaultKey`, then checks its signature with the public key that `publicKeyOf` gives for its author, null for an
 * unknown one. Nothing of its content comes out before both hold.
 */
export function openEntry(entry: Uint8Array, vault: Identifier, vaultKey: Secret, publicKeyOf: (author: Identifier) => Uint8Array | null): JournalEntry {
  checkLayout(entry)
  const place = { vault, identifier: identifierOf(entry.subarray(identifierAt, nonceAt)), epoch: readU32(entry, epochAt) }
  const ad = associatedData(place)
  const signed = unpad(aeadOpen(vaultKey, entry.slice(nonceAt, sealedAt), ad, entry.subarray(sealedAt)), entryTiers)
  if (signed.length < signatureBytes) throw new RefusedBytes('content')
  const body = signed.slice(signatureBytes)
  const { author, counter, records } = readBody(body)
  const publicKey = publicKeyOf(author)
  if (!publicKey) throw new RefusedBytes('author')
  if (!ed25519Verify(publicKey, concat(ad, body), signed.subarray(0, signatureBytes))) throw new RefusedBytes('signature')
  return { identifier: place.identifier, epoch: place.epoch, author, counter, records, body }
}

function checkLayout(entry: Uint8Array): void {
  if (entry.length === 0) throw new RefusedBytes('length')
  if (entry[0] !== version) throw new RefusedBytes('version')
  if (!entryTiers.includes(entry.length - sealedAt - tagBytes)) throw new RefusedBytes('length')
}

function readBody(body: Uint8Array): Pick<JournalEntry, 'author' | 'counter' | 'records'> {
  const content = signedJson(body)
  const author = parseIdentifier(content['author'])
  const { records } = content
  const counter = asInteger(content['counter'])
  if (!author || !Array.isArray(records) || !counter) throw new RefusedBytes('content')
  return { author, counter, records }
}
