export type Bytes = Uint8Array<ArrayBuffer>

export function concat(...pieces: Uint8Array[]): Bytes {
  const all = new Uint8Array(pieces.reduce((size, piece) => size + piece.length, 0))
  let at = 0
  for (const piece of pieces) {
    all.set(piece, at)
    at += piece.length
  }
  return all
}

/** The bytes of a label or of an address, which hold ASCII only. */
export const ascii = (text: string): Bytes => new TextEncoder().encode(text)

/** Lowercase hexadecimal digits: how an identifier is written. */
export const hex = (bytes: Uint8Array): string => Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')

/** Base64url without padding: how other bytes are written in JSON and in a QR code. */
export const base64url = (bytes: Uint8Array): string => btoa(Array.from(bytes, (byte) => String.fromCharCode(byte)).join('')).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')

/** The bytes that `text` writes in base64url, or null when it is not the one way to write them. */
export function readBase64url(text: string): Bytes | null {
  if (!/^[\w-]*$/.test(text) || text.length % 4 === 1) return null
  const bytes = Uint8Array.from(atob(text.replaceAll('-', '+').replaceAll('_', '/')), (letter) => letter.charCodeAt(0))
  return base64url(bytes) === text ? bytes : null
}

/** Unpredictable bytes, for a key, a nonce or an identifier. */
export const randomBytes = (size: number): Bytes => crypto.getRandomValues(new Uint8Array(size))

/** 4 bytes, the strongest first. */
export function u32(value: number): Bytes {
  if (!Number.isInteger(value) || value < 0 || value > 0xffff_ffff) throw new RangeError(`${value} does not fit in 32 bits`)
  const bytes = new Uint8Array(4)
  new DataView(bytes.buffer).setUint32(0, value)
  return bytes
}

/** `bytes` after their length in 2 bytes. */
export function withLength(bytes: Uint8Array): Bytes {
  if (bytes.length > 0xffff) throw new RangeError(`${bytes.length} does not fit in 16 bits`)
  return concat(new Uint8Array([bytes.length >> 8, bytes.length & 255]), bytes)
}

export const readU16 = (bytes: Uint8Array, at: number): number => bytes[at]! * 256 + bytes[at + 1]!
export const readU32 = (bytes: Uint8Array, at: number): number => new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength).getUint32(at)

/** `size` bytes of `blob` from `at`, or as many as it has: the rest of a file stays on its disk. */
export const readBlob = async (blob: Blob, at: number, size: number): Promise<Bytes> => new Uint8Array(await blob.slice(at, at + size).arrayBuffer())
