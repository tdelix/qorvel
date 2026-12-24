import { readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { extname, join } from 'node:path'
import { brotliCompressSync, constants, gzipSync } from 'node:zlib'

/** The pictures and the fonts are compressed as they are. */
const compressible = new Set(['.css', '.html', '.js', '.json', '.svg', '.txt', '.wasm'])

/**
 * Leaves beside each file of a built site its compressed copies, `<file>.br` and `<file>.gz`, which the server sends to the
 * browsers that take them. A copy that spares nothing is not made. Comes last: a copy says what its file held.
 */
export function compressSite(folder: string): void {
  for (const entry of readdirSync(folder, { recursive: true, withFileTypes: true })) {
    if (!entry.isFile() || !compressible.has(extname(entry.name))) continue
    const path = join(entry.parentPath, entry.name)
    const content = readFileSync(path)
    const copies = {
      br: brotliCompressSync(content, { params: { [constants.BROTLI_PARAM_QUALITY]: constants.BROTLI_MAX_QUALITY, [constants.BROTLI_PARAM_SIZE_HINT]: content.length } }),
      gz: gzipSync(content, { level: constants.Z_BEST_COMPRESSION }),
    }
    for (const [extension, copy] of Object.entries(copies)) if (copy.length < content.length) writeFileSync(`${path}.${extension}`, copy)
  }
}
