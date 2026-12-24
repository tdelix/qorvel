import { sealAttachment } from '../crypto/attachment.ts'
import { base64url, randomBytes, type Bytes } from '../crypto/bytes.ts'
import { identifierOf, type Identifier } from '../crypto/identifier.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { attachmentTiers, tierAbove } from '../crypto/padding.ts'
import { Secret } from '../crypto/secret.ts'
import { wrapFileKey } from '../crypto/wrapped-key.ts'
import { nameOf } from './source-entry.ts'

/** `large`: over 50 MiB once padded. `wrong`: no address in it. */
export type FileProblem = 'large' | 'wrong'

/** Its message tells nothing of the file, not even its name. */
export class RefusedFile extends Error {
  override readonly name = 'RefusedFile'

  constructor(readonly why: FileProblem) {
    super(`file refused: ${why}`)
  }
}

/** An M3U file as the storage is to have it. `attachment` is what the record of its source says of it: its key is wrapped, and is to be read nowhere else. */
export type SealedFile = {
  vault: Identifier
  identifier: Identifier
  sealed: Bytes
  attachment: { attachment_id: string; attachment_key: string; attachment_sha256: string; attachment_size: number; attachment_raw_size: number }
}

/** What the source of `file` is called: as `typed`, or as the file without its end. */
export const nameOfFile = (typed: string, file: File): string => nameOf(typed) || nameOf(file.name.replace(/\.[^.]*$/, '')) || 'M3U'

/** Seals `file` for the vault of `keyring`. Nothing leaves. Fails with `RefusedFile`. */
export async function sealFile(file: File, keyring: Keyring): Promise<SealedFile> {
  if (tierAbove(attachmentTiers, file.size) === undefined) throw new RefusedFile('large')
  const content = new Uint8Array(await file.arrayBuffer())
  if (!hasAddress(content)) throw new RefusedFile('wrong')
  const place = { vault: keyring.vault, identifier: identifierOf(randomBytes(16)) }
  const fileKey = new Secret(randomBytes(32))
  try {
    const { sealed, facts } = await sealAttachment(content, 'sourceFile', place, fileKey)
    const attachment = {
      attachment_id: place.identifier,
      attachment_key: base64url(wrapFileKey(fileKey, keyring.vaultKey, place, keyring.epoch)),
      attachment_sha256: base64url(facts.sha256),
      attachment_size: facts.size,
      // The record has no way to leave it out: the same size tells that the content is not compressed.
      attachment_raw_size: facts.size,
    }
    return { ...place, sealed, attachment }
  } finally {
    fileKey.close()
  }
}

const pieceBytes = 1024 * 1024
/** Far more than the start of any line. */
const overlapBytes = 1024

/** The app reads as a list whatever has a line that is no comment. Without one address, a TV would find nothing to play. */
function hasAddress(content: Bytes): boolean {
  const decoder = new TextDecoder('latin1')
  for (let at = 0; at < content.length; at += pieceBytes) {
    if (/(?:^|[\r\n])(?:ï»¿)?[ \t]*[a-z][a-z0-9+.-]*:\/\//i.test(decoder.decode(content.subarray(Math.max(0, at - overlapBytes), at + pieceBytes)))) return true
  }
  return false
}
