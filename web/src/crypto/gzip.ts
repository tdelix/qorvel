import { concat, type Bytes } from './bytes.ts'
import { RefusedBytes, type Check } from './refused.ts'

/** What is compressed at a time. */
const rawPiece = 65_536
/** What is decompressed at a time. One byte can give a thousand: 4 MiB at most come out before the next look at the limit. */
const compressedPiece = 4096

export async function gzip(content: Uint8Array): Promise<Bytes> {
  const pieces: Uint8Array[] = []
  for await (const piece of through(content, rawPiece, new CompressionStream('gzip'))) pieces.push(piece)
  return concat(...pieces)
}

/** The `size` bytes that `content` holds in gzip. Refused as soon as it gives more, when it gives fewer, and by all that `gunzipUpTo` checks. */
export async function gunzip(content: Uint8Array, size: number): Promise<Bytes> {
  const raw = await inflate(content, size, 'content')
  if (raw.length !== size) throw new RefusedBytes('content')
  return raw
}

/**
 * What `content` holds in gzip, for whoever does not know its size: refused as soon as it is more than `limit` bytes, and when it is not one
 * gzip member with the shortest header and nothing after.
 */
export const gunzipUpTo = (limit: number, content: Uint8Array): Promise<Bytes> => inflate(content, limit, 'tooLarge')

/** No more than `limit` bytes: `beyond` is what refuses them. */
async function inflate(content: Uint8Array, limit: number, beyond: Check): Promise<Bytes> {
  // The fourth byte is the flags: a name, a comment or another optional field.
  if (content.length < 18 || content[3] !== 0) throw new RefusedBytes('content')
  const pieces: Uint8Array[] = []
  let read = 0
  try {
    for await (const piece of through(content, compressedPiece, new DecompressionStream('gzip'))) {
      read += piece.length
      if (read > limit) break
      pieces.push(piece)
    }
  } catch {
    throw new RefusedBytes('content')
  }
  if (read > limit) throw new RefusedBytes(beyond)
  // The browser itself has to refuse what follows a member. The size at the very end tells of it too.
  if (new DataView(content.buffer, content.byteOffset).getUint32(content.length - 4, true) !== read) throw new RefusedBytes('content')
  return concat(...pieces)
}

/** Leaving the loop early stops the work. Not every browser can loop over a stream itself. */
async function* through(content: Uint8Array, pieceBytes: number, change: GenericTransformStream): AsyncGenerator<Uint8Array> {
  let at = 0
  const source = new ReadableStream<Uint8Array>({
    pull(controller) {
      if (at < content.length) controller.enqueue(content.slice(at, (at += pieceBytes)))
      else controller.close()
    },
  })
  const reader = (source.pipeThrough(change) as ReadableStream<Uint8Array>).getReader()
  try {
    for (let next = await reader.read(); !next.done; next = await reader.read()) yield next.value
  } finally {
    await reader.cancel().catch(() => {})
  }
}
