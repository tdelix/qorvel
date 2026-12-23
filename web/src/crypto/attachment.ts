import { keyBytes } from './aead.ts'
import { ascii, concat, hex, randomBytes, type Bytes } from './bytes.ts'
import { gunzip, gzip } from './gzip.ts'
import { sha256 } from './hash.ts'
import { identifierBytes, type Identifier } from './identifier.ts'
import { attachmentTiers, paddingMark, tierAbove } from './padding.ts'
import { RefusedBytes } from './refused.ts'
import { requireSize, type Secret } from './secret.ts'
import { sodium } from './sodium.ts'

const version = 1
const headerBytes = 24
const startBytes = 1 + headerBytes
const chunkBytes = 65_536
const sealedChunkBytes = chunkBytes + 17
// The tags of crypto_secretstream_xchacha20poly1305: another chunk follows, or this is the last one.
const tagMessage = 0
const tagFinal = 3

/** What an attachment holds, and so whether it is compressed. */
export type AttachmentKind = keyof typeof isCompressed
const isCompressed = {
  channelIndex: true,
  snapshot: true,
  /** An M3U file. Its addresses hold the credentials of the provider: once compressed, its size could tell about them. */
  sourceFile: false,
}

/** What an attachment belongs to. It opens there alone. */
export type AttachmentPlace = { vault: Identifier; identifier: Identifier }

/** What the signed entry that cites an attachment says of it. */
export type AttachmentFacts = {
  /** Of the sealed bytes. */
  sha256: Bytes
  /** Length of the content before padding. */
  size: number
  /** Its length once decompressed, null when it is not compressed. */
  rawSize: number | null
}

const associatedData = ({ vault, identifier }: AttachmentPlace): Bytes => concat(ascii('qorvel/v1/blob'), identifierBytes(vault), identifierBytes(identifier))

/** Lends a secretstream state to `use`, then changes its key for one that the old one cannot be found from. */
function withStream<Result>(fileKey: Secret, header: Uint8Array, use: (state: ReturnType<typeof sodium.crypto_secretstream_xchacha20poly1305_init_pull>) => Result): Result {
  requireSize('a file key', fileKey, keyBytes)
  requireSize('a header', { size: header.length }, headerBytes)
  // The state is the same to write as to read. Starting it to write would draw the header, which a test has to know.
  const state = fileKey.read((bytes) => sodium.crypto_secretstream_xchacha20poly1305_init_pull(header, bytes))
  try {
    return use(state)
  } finally {
    sodium.crypto_secretstream_xchacha20poly1305_rekey(state)
  }
}

/**
 * Compresses `content` when its kind allows it, pads it, then encrypts it in chunks of 64 KiB. `fileKey` serves for this one attachment.
 * Refused when the padded size goes over 50 MiB. Only a test gives the header.
 */
export async function sealAttachment(
  content: Uint8Array,
  kind: AttachmentKind,
  place: AttachmentPlace,
  fileKey: Secret,
  header: Uint8Array = randomBytes(headerBytes),
): Promise<{ sealed: Bytes; facts: AttachmentFacts }> {
  const stored = isCompressed[kind] ? await gzip(content) : content
  const tier = tierAbove(attachmentTiers, stored.length)
  if (tier === undefined) throw new RefusedBytes('tooLarge')
  const count = tier / chunkBytes
  const ad = associatedData(place)
  const sealed = new Uint8Array(startBytes + count * sealedChunkBytes)
  sealed[0] = version
  sealed.set(header, 1)
  withStream(fileKey, header, (state) => {
    for (let index = 0; index < count; index++) {
      const chunk = new Uint8Array(chunkBytes)
      chunk.set(stored.subarray(index * chunkBytes, (index + 1) * chunkBytes))
      if (Math.floor(stored.length / chunkBytes) === index) chunk[stored.length % chunkBytes] = paddingMark
      const tag = index === count - 1 ? tagFinal : tagMessage
      sealed.set(sodium.crypto_secretstream_xchacha20poly1305_push(state, chunk, ad, tag), startBytes + index * sealedChunkBytes)
    }
  })
  return { sealed, facts: { sha256: sha256(sealed), size: stored.length, rawSize: isCompressed[kind] ? content.length : null } }
}

/** The content of `sealed`, decompressed. Nothing of it comes out unless every check passed, the hash that `facts` give included. */
export async function openAttachment(sealed: Uint8Array, place: AttachmentPlace, fileKey: Secret, facts: AttachmentFacts): Promise<Bytes> {
  const tier = facts.size >= 0 ? tierAbove(attachmentTiers, facts.size) : undefined
  if (tier === undefined) throw new RefusedBytes('tooLarge')
  if (sealed.length === 0) throw new RefusedBytes('length')
  if (sealed[0] !== version) throw new RefusedBytes('version')
  if (sealed.length < startBytes) throw new RefusedBytes('length')
  const count = tier / chunkBytes
  const ad = associatedData(place)
  const padded = new Uint8Array(tier)
  withStream(fileKey, sealed.slice(1, startBytes), (state) => {
    for (let index = 0; index < count; index++) {
      const start = startBytes + index * sealedChunkBytes
      if (sealed.length < start + sealedChunkBytes) throw new RefusedBytes('length')
      const opened = sodium.crypto_secretstream_xchacha20poly1305_pull(state, sealed.subarray(start, start + sealedChunkBytes), ad)
      if (!opened) throw new RefusedBytes('decryption')
      if (opened.tag !== (index === count - 1 ? tagFinal : tagMessage)) throw new RefusedBytes('length')
      padded.set(opened.message, index * chunkBytes)
    }
  })
  if (padded[facts.size] !== paddingMark || padded.subarray(facts.size + 1).some((byte) => byte !== 0)) throw new RefusedBytes('padding')
  if (sealed.length !== startBytes + count * sealedChunkBytes) throw new RefusedBytes('length')
  if (hex(sha256(sealed)) !== hex(facts.sha256)) throw new RefusedBytes('hash')
  const stored = padded.slice(0, facts.size)
  return facts.rawSize === null ? stored : gunzip(stored, facts.rawSize)
}
