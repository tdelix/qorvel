import { aeadOpen, aeadSeal, keyBytes, nonceBytes, tagBytes } from './aead.ts'
import type { AttachmentPlace } from './attachment.ts'
import { ascii, concat, randomBytes, u32, type Bytes } from './bytes.ts'
import { identifierBytes, type Identifier } from './identifier.ts'
import { RefusedBytes } from './refused.ts'
import { requireSize, Secret } from './secret.ts'

/** Size of a key wrapped under another: nonce, then the encrypted key and its tag. */
export const wrappedKeyBytes = nonceBytes + keyBytes + tagBytes

const vaultKeyData = (vault: Identifier, epoch: number): Bytes => concat(ascii('qorvel/v1/vk-chain'), identifierBytes(vault), u32(epoch), u32(epoch - 1))
const fileKeyData = ({ vault, identifier }: AttachmentPlace, epoch: number): Bytes => concat(ascii('qorvel/v1/file-key'), identifierBytes(vault), u32(epoch), identifierBytes(identifier))

/** Encrypts `former`, the vault key of the epoch before `epoch`, under `vaultKey`, that of `epoch`. Only a test gives the nonce. */
export function wrapVaultKey(former: Secret, vaultKey: Secret, vault: Identifier, epoch: number, nonce: Uint8Array = randomBytes(nonceBytes)): Bytes {
  requireSize('a vault key', former, keyBytes)
  return concat(nonce, former.read((bytes) => aeadSeal(vaultKey, nonce, vaultKeyData(vault, epoch), bytes)))
}

/** The vault key of the epoch before `epoch`, found with `vaultKey`, that of `epoch`. The caller closes it. */
export const unwrapVaultKey = (wrapped: Uint8Array, vaultKey: Secret, vault: Identifier, epoch: number): Secret => unwrap(wrapped, vaultKey, vaultKeyData(vault, epoch))

/** Encrypts the key of an attachment under `vaultKey`, the key of the epoch of the entry or snapshot that cites it. Only a test gives the nonce. */
export function wrapFileKey(fileKey: Secret, vaultKey: Secret, place: AttachmentPlace, epoch: number, nonce: Uint8Array = randomBytes(nonceBytes)): Bytes {
  requireSize('a file key', fileKey, keyBytes)
  return concat(nonce, fileKey.read((bytes) => aeadSeal(vaultKey, nonce, fileKeyData(place, epoch), bytes)))
}

/** The key inside `wrapped`, which the caller closes. Refused for another attachment, epoch or vault. */
export const unwrapFileKey = (wrapped: Uint8Array, vaultKey: Secret, place: AttachmentPlace, epoch: number): Secret => unwrap(wrapped, vaultKey, fileKeyData(place, epoch))

function unwrap(wrapped: Uint8Array, vaultKey: Secret, ad: Bytes): Secret {
  if (wrapped.length !== wrappedKeyBytes) throw new RefusedBytes('length')
  return new Secret(aeadOpen(vaultKey, wrapped.slice(0, nonceBytes), ad, wrapped.subarray(nonceBytes)))
}
