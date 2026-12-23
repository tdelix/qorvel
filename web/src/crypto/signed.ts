import { aeadOpen, aeadSeal, nonceBytes, tagBytes } from './aead.ts'
import { ascii, concat, randomBytes, readU32, u32, type Bytes } from './bytes.ts'
import { ed25519Verify, signatureBytes, type Signer } from './ed25519.ts'
import { identifierBytes, identifierOf, parseIdentifier, type Identifier } from './identifier.ts'
import { entryTiers, pad, unpad } from './padding.ts'
import { RefusedBytes } from './refused.ts'
import type { Secret } from './secret.ts'
import { signedJson, type JsonObject } from './signed-json.ts'

const version = 1
const epochAt = 1
const identifierAt = 5
const nonceAt = 21
const sealedAt = nonceAt + nonceBytes

/** Where something signed by a device of the vault stands. Its author and its storage bind it there: it is read nowhere else. */
export type SignedPlace = { vault: Identifier; identifier: Identifier; epoch: number }

/** What a place is for. Nothing signed for one use is read for another. */
export type SignedLabel = 'qorvel/v1/rec' | 'qorvel/v1/snapshot'

/** The public key that proves what `author` signs, null for an unknown one. */
export type PublicKeyOf = (author: Identifier) => Uint8Array | null

/** What `author` signed at `place`: its `body`, which says `content`. */
export type Signed<Content> = { place: SignedPlace; author: Identifier; content: Content; body: Bytes }

const associatedData = (label: SignedLabel, { vault, identifier, epoch }: SignedPlace): Bytes =>
  concat(ascii(label), identifierBytes(vault), identifierBytes(identifier), u32(epoch))

/** Signs `body`, pads it and encrypts it under `vaultKey`, the key of the epoch of `place`. Only a test gives the nonce. */
export async function sealSigned(
  body: Uint8Array,
  label: SignedLabel,
  place: SignedPlace,
  vaultKey: Secret,
  author: Signer,
  nonce: Uint8Array = randomBytes(nonceBytes),
): Promise<Bytes> {
  const ad = associatedData(label, place)
  const padded = pad(concat(await author.sign(concat(ad, body)), body), entryTiers)
  return concat(Uint8Array.of(version), u32(place.epoch), identifierBytes(place.identifier), nonce, aeadSeal(vaultKey, nonce, ad, padded))
}

/** The epoch that `sealed` says it is of, to find its vault key. Nothing vouches for it before `openSigned`. */
export function signedEpoch(sealed: Uint8Array): number {
  checkLayout(sealed)
  return readU32(sealed, epochAt)
}

/** The identifier that `sealed` has in the clear, by which the storage knows it. */
export function signedIdentifier(sealed: Uint8Array): Identifier {
  checkLayout(sealed)
  return identifierOf(sealed.subarray(identifierAt, nonceAt))
}

/**
 * Decrypts `sealed` with `vaultKey`, reads it with `contentOf`, null for what should not be inside, then checks its signature with the public
 * key of its author. Nothing of its content comes out before all of it holds.
 */
export function openSigned<Content>(
  sealed: Uint8Array,
  label: SignedLabel,
  vault: Identifier,
  vaultKey: Secret,
  publicKeyOf: PublicKeyOf,
  contentOf: (said: JsonObject, place: SignedPlace) => Content | null,
): Signed<Content> {
  checkLayout(sealed)
  const place = { vault, identifier: identifierOf(sealed.subarray(identifierAt, nonceAt)), epoch: readU32(sealed, epochAt) }
  const ad = associatedData(label, place)
  const signed = unpad(aeadOpen(vaultKey, sealed.slice(nonceAt, sealedAt), ad, sealed.subarray(sealedAt)), entryTiers)
  if (signed.length < signatureBytes) throw new RefusedBytes('content')
  const body = signed.slice(signatureBytes)
  const said = signedJson(body)
  const author = parseIdentifier(said['author'])
  const content = contentOf(said, place)
  if (!author || content === null) throw new RefusedBytes('content')
  const publicKey = publicKeyOf(author)
  if (!publicKey) throw new RefusedBytes('author')
  if (!ed25519Verify(publicKey, concat(ad, body), signed.subarray(0, signatureBytes))) throw new RefusedBytes('signature')
  return { place, author, content, body }
}

function checkLayout(sealed: Uint8Array): void {
  if (sealed.length === 0) throw new RefusedBytes('length')
  if (sealed[0] !== version) throw new RefusedBytes('version')
  if (!entryTiers.includes(sealed.length - sealedAt - tagBytes)) throw new RefusedBytes('length')
}
