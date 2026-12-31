import { keyBytes } from './aead.ts'
import { openAttachment, sealAttachment, type AttachmentFacts } from './attachment.ts'
import { base64url, randomBytes, readBase64url, type Bytes } from './bytes.ts'
import type { Signer } from './ed25519.ts'
import { identifierBytes, identifierOf, parseIdentifier, recoveryIdentifier, type Identifier } from './identifier.ts'
import type { Keyring } from './keyring.ts'
import { readCovered, type SeenCounters } from './keyring-body.ts'
import { RefusedBytes } from './refused.ts'
import { Secret } from './secret.ts'
import { asInteger, asObject, signedValue } from './signed-json.ts'
import { openSigned, sealSigned, type PublicKeyOf } from './signed.ts'
import { unwrapFileKey, wrapFileKey, wrappedKeyBytes } from './wrapped-key.ts'

const label = 'qorvel/v1/snapshot'

const hashBytes = 32
/** No device has a size over it to say. */
const largestSize = 2 ** 31 - 1

/** What a snapshot or a backup holds at most, once decompressed: a TV has to read it whole. */
export const mostStateBytes = 32 * 1_048_576

/** The longest header that a storage takes. */
const mostHeaderBytes = 65_536

/** The header of a snapshot, read and proved to come from `author`. */
export type SnapshotHeader = {
  epoch: number
  author: Identifier
  /** What `author` had seen of the journal of each device. */
  covered: Map<Identifier, SeenCounters>
  attachment: SnapshotReference
}

/** How the header cites its attachment: `wrappedKey` is its key, wrapped for the epoch of the header. */
export type SnapshotReference = { identifier: Identifier; wrappedKey: Bytes; facts: AttachmentFacts & { rawSize: number } }

/** A snapshot to publish: `sealed` is its attachment, to be stored as `identifier` first. */
export type SealedSnapshot = { identifier: Identifier; sealed: Bytes; header: Bytes }

/** What `author` signs of a snapshot, and `sealSigned` encrypts. */
export function snapshotBody(author: Identifier, covered: ReadonlyMap<Identifier, SeenCounters>, { identifier, wrappedKey, facts }: SnapshotReference): Bytes {
  if (author === recoveryIdentifier) throw new RangeError('this identifier is not that of a device')
  const attachment = { id: identifier, key: base64url(wrappedKey), sha256: base64url(facts.sha256), size: facts.size, rawSize: facts.rawSize }
  const seen = Object.fromEntries([...covered].map(([name, { max, gaps }]) => [name, { max, gaps }]))
  return new TextEncoder().encode(JSON.stringify({ author, covered: seen, attachment }))
}

/** A snapshot of `state`, a list of records with their credentials in clear, under the vault key of `keyring`. Refused when no reader would take it for its size. */
export async function sealSnapshot(
  { vault, epoch, vaultKey }: Pick<Keyring, 'vault' | 'epoch' | 'vaultKey'>,
  author: Identifier,
  signer: Signer,
  covered: ReadonlyMap<Identifier, SeenCounters>,
  state: object[],
): Promise<SealedSnapshot> {
  const content = new TextEncoder().encode(JSON.stringify(state))
  if (content.length > mostStateBytes) throw new RefusedBytes('tooLarge')
  const identifier = identifierOf(randomBytes(identifierBytes(vault).length))
  const place = { vault, identifier }
  const fileKey = new Secret(randomBytes(keyBytes))
  try {
    const { sealed, facts } = await sealAttachment(content, 'snapshot', place, fileKey)
    const reference = { identifier, wrappedKey: wrapFileKey(fileKey, vaultKey, place, epoch), facts: { ...facts, rawSize: content.length } }
    const header = await sealSigned(snapshotBody(author, covered, reference), label, { ...place, epoch }, vaultKey, signer)
    if (header.length > mostHeaderBytes) throw new RefusedBytes('tooLarge')
    return { identifier, sealed, header }
  } finally {
    fileKey.close()
  }
}

/** As `openSigned`. A header that cites another attachment than the one it is sealed for is refused. */
export function openSnapshotHeader(header: Uint8Array, vault: Identifier, vaultKey: Secret, publicKeyOf: PublicKeyOf): SnapshotHeader {
  const { place, author, content } = openSigned(header, label, vault, vaultKey, publicKeyOf, (said, { identifier }) => {
    const attachment = readReference(said['attachment'])
    return attachment?.identifier === identifier ? { covered: readCovered(said['covered']), attachment } : null
  })
  return { epoch: place.epoch, author, ...content }
}

/**
 * The state in `sealed`, the attachment that `header` cites: records, as an entry of the journal has them, for `readRecords`. `vaultKey` is the
 * key of the epoch of `header`. Nothing comes out before every check passed.
 */
export async function openSnapshotState(sealed: Uint8Array, { epoch, attachment }: SnapshotHeader, vault: Identifier, vaultKey: Secret): Promise<unknown[]> {
  if (attachment.facts.rawSize > mostStateBytes) throw new RefusedBytes('tooLarge')
  const place = { vault, identifier: attachment.identifier }
  const fileKey = unwrapFileKey(attachment.wrappedKey, vaultKey, place, epoch)
  try {
    const state = signedValue(await openAttachment(sealed, place, fileKey, attachment.facts))
    if (!Array.isArray(state)) throw new RefusedBytes('content')
    return state
  } finally {
    fileKey.close()
  }
}

/** Null unless it is whole. A state is compressed: how long it is has to be told. */
function readReference(value: unknown): SnapshotReference | null {
  const said = asObject(value) ?? {}
  const identifier = parseIdentifier(said['id'])
  const [wrappedKey, sha256] = [binary(said['key'], wrappedKeyBytes), binary(said['sha256'], hashBytes)]
  const [size, rawSize] = [asInteger(said['size']), asInteger(said['rawSize'])]
  if (!identifier || !wrappedKey || !sha256 || size === null || size > largestSize || rawSize === null) return null
  return { identifier, wrappedKey, facts: { sha256, size, rawSize } }
}

function binary(value: unknown, size: number): Bytes | null {
  const bytes = typeof value === 'string' ? readBase64url(value) : null
  return bytes?.length === size ? bytes : null
}
