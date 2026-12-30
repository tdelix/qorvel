import { keyBytes } from './aead.ts'
import { sealAttachment } from './attachment.ts'
import { ascii, base64url, concat, randomBytes, u32, type Bytes } from './bytes.ts'
import { signatureBytes, type Signer } from './ed25519.ts'
import { sealEnvelope } from './envelope.ts'
import { identifierBytes, identifierOf, recoveryIdentifier, type Identifier } from './identifier.ts'
import type { Keyring } from './keyring.ts'
import type { SeenCounters } from './keyring-body.ts'
import { RefusedBytes } from './refused.ts'
import { Secret } from './secret.ts'
import { mostStateBytes } from './snapshot.ts'

/**
 * A backup of `state`, a list of records with their credentials in clear, that the 24 words of `keyring` alone open; `openBackup` reads it. `keyring`, the one in force, goes with it.
 * `covered` is what `author`, whose `signer` it is, had seen of the journal of each device. Refused when no reader would take it for its size.
 */
export async function sealBackup(
  { vault, epoch, bytes, body: { recovery } }: Pick<Keyring, 'vault' | 'epoch' | 'bytes' | 'body'>,
  author: Identifier,
  signer: Signer,
  covered: ReadonlyMap<Identifier, SeenCounters>,
  state: object[],
): Promise<Bytes> {
  if (author === recoveryIdentifier) throw new RangeError('this identifier is not that of a device')
  const identifier = identifierOf(randomBytes(16))
  const place = concat(identifierBytes(vault), u32(epoch), identifierBytes(identifier))
  const seen = Object.fromEntries([...covered].map(([name, { max, gaps }]) => [name, { max, gaps }]))
  const body = new TextEncoder().encode(JSON.stringify({ author, covered: seen, keyring: base64url(bytes), state }))
  if (body.length + signatureBytes > mostStateBytes) throw new RefusedBytes('tooLarge')
  const signature = await signer.sign(concat(ascii('qorvel/v1/backup'), place, body))
  const fileKey = new Secret(randomBytes(keyBytes))
  try {
    const envelope = await sealEnvelope(fileKey, recovery.sealingKey, { use: 'backupKeyToRecovery', vault, epoch })
    const { sealed } = await sealAttachment(concat(signature, body), 'snapshot', { vault, identifier }, fileKey)
    return concat(ascii('QORVEL'), Uint8Array.of(1), place, envelope, sealed)
  } finally {
    fileKey.close()
  }
}
