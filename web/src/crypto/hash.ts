// The standard build of libsodium.js has neither SHA-256 nor HMAC-SHA256, although its types and its documentation name them.
import { expand, extract } from '@noble/hashes/hkdf.js'
import { sha256 as nobleSha256 } from '@noble/hashes/sha2.js'
import type { Bytes } from './bytes.ts'
import { Secret } from './secret.ts'

/** SHA-256 of the pieces put end to end. */
export function sha256(...pieces: Uint8Array[]): Bytes {
  const hash = nobleSha256.create()
  for (const piece of pieces) hash.update(piece)
  return hash.digest()
}

/** HKDF-SHA256 (RFC 5869): `length` bytes derived from `ikm` for the one use that `info` names. No salt counts as 32 zero bytes. */
export function hkdfSha256(ikm: Secret, info: Uint8Array, length: number, salt?: Uint8Array): Secret {
  const prk = ikm.read((bytes) => extract(nobleSha256, bytes, salt))
  try {
    return new Secret(expand(nobleSha256, prk, info, length))
  } finally {
    prk.fill(0)
  }
}
