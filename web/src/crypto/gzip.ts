import { concat, type Bytes } from './bytes.ts'
import { RefusedBytes } from './refused.ts'

export async function gzip(content: Uint8Array): Promise<Bytes> {
  const pieces: Uint8Array[] = []
  for await (const piece of through(content, new CompressionStream('gzip'))) pieces.push(piece)
  return concat(...pieces)
}

/**
 * The `size` bytes that `content` holds in gzip. Refused as soon as it gives more, when it gives fewer, and when it is not one gzip
 * member with the shortest header and nothing after. The browser itself has to refuse what follows a member; the size at the very end
 * tells of it too.
 */
export async function gunzip(content: Uint8Array, size: number): Promise<Bytes> {
  // The fourth byte is the flags: a name, a comment or another optional field.
  if (content.length < 18 || content[3] !== 0 || new DataView(content.buffer, content.byteOffset).getUint32(content.length - 4, true) !== size) throw new RefusedBytes('content')
  const pieces: Uint8Array[] = []
  let read = 0
  try {
    for await (const piece of through(content, new DecompressionStream('gzip'))) {
      read += piece.length
      if (read > size) break
      pieces.push(piece)
    }
  } catch {
    throw new RefusedBytes('content')
  }
  if (read !== size) throw new RefusedBytes('content')
  return concat(...pieces)
}

/** Leaving the loop early stops the work. Not every browser can loop over a stream itself. */
async function* through(content: Uint8Array, change: GenericTransformStream): AsyncGenerator<Uint8Array> {
  const reader = (new Blob([new Uint8Array(content)]).stream().pipeThrough(change) as ReadableStream<Uint8Array>).getReader()
  try {
    for (let next = await reader.read(); !next.done; next = await reader.read()) yield next.value
  } finally {
    await reader.cancel().catch(() => {})
  }
}
