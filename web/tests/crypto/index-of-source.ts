import { sealAttachment } from '../../src/crypto/attachment.ts'
import { base64url, randomBytes, type Bytes } from '../../src/crypto/bytes.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import type { Identifier } from '../../src/crypto/identifier.ts'
import type { Keyring } from '../../src/crypto/keyring.ts'
import { Secret } from '../../src/crypto/secret.ts'
import { wrapFileKey } from '../../src/crypto/wrapped-key.ts'

/** The fields of the record that cites an index, by their names there. */
export type IndexRecord = Record<'attachment_id' | 'attachment_key' | 'attachment_sha256' | 'digest' | 'author', string> & Record<'attachment_size' | 'attachment_raw_size' | 'made_at', number>

/** An index as the device that refreshes its source sends it. The site writes none: this is for tests alone. */
export async function sealIndex(content: Bytes, identifier: Identifier, keyring: Keyring, epoch = keyring.epoch): Promise<{ sealed: Bytes; record: IndexRecord }> {
  const place = { vault: keyring.vault, identifier }
  const [fileKey, vaultKey] = [new Secret(randomBytes(32)), keyring.vaultKeyOf(epoch)!]
  const { sealed, facts } = await sealAttachment(content, 'channelIndex', place, fileKey)
  const record = {
    attachment_id: identifier,
    attachment_key: base64url(wrapFileKey(fileKey, vaultKey, place, epoch)),
    attachment_sha256: base64url(facts.sha256),
    attachment_size: facts.size,
    attachment_raw_size: facts.rawSize!,
    digest: base64url(sha256(content)),
    made_at: 1,
    author: 'd1'.repeat(16),
  }
  fileKey.close()
  vaultKey.close()
  return { sealed, record }
}
