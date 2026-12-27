import { openAttachment, type AttachmentFacts } from './attachment.ts'
import { readBase64url, type Bytes } from './bytes.ts'
import { parseIdentifier, type Identifier } from './identifier.ts'
import { readCovered, type SeenCounters } from './keyring-body.ts'
import { RefusedBytes } from './refused.ts'
import type { Secret } from './secret.ts'
import { asInteger, asObject, signedValue } from './signed-json.ts'
import { openSigned, type PublicKeyOf } from './signed.ts'
import { unwrapFileKey, wrappedKeyBytes } from './wrapped-key.ts'

const hashBytes = 32
/** No device has a size over it to say. */
const largestSize = 2 ** 31 - 1

/** What a snapshot or a backup holds at most, once decompressed: a TV has to read it whole. */
export const mostStateBytes = 32 * 1_048_576

/** The header of a snapshot, read and proved to come from `author`. */
export type SnapshotHeader = {
  epoch: number
  author: Identifier
  /** What `author` had seen of the journal of each device. */
  covered: Map<Identifier, SeenCounters>
  attachment: SnapshotReference
}

/** How the header cites its attachment: `wrappedKey` is its key, wrapped for the epoch of the header. */
type SnapshotReference = { identifier: Identifier; wrappedKey: Bytes; facts: AttachmentFacts & { rawSize: number } }

/** As `openSigned`. A header that cites another attachment than the one it is sealed for is refused. */
export function openSnapshotHeader(header: Uint8Array, vault: Identifier, vaultKey: Secret, publicKeyOf: PublicKeyOf): SnapshotHeader {
  const { place, author, content } = openSigned(header, 'qorvel/v1/snapshot', vault, vaultKey, publicKeyOf, (said, { identifier }) => {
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
