import { aeadOpen, aeadSeal, keyBytes, nonceBytes, tagBytes } from './aead.ts'
import { ascii, concat, randomBytes, u32, type Bytes } from './bytes.ts'
import { hkdfSha256, sha256 } from './hash.ts'
import { identifierBytes, recoveryIdentifier, type Identifier } from './identifier.ts'
import { RefusedBytes } from './refused.ts'
import { requireSize, Secret } from './secret.ts'
import { recipientOf, type Recipient } from './x25519.ts'

const version = 1
const nonceAt = 1 + keyBytes
const sealedKeyAt = nonceAt + nonceBytes
export const envelopeBytes = sealedKeyAt + keyBytes + tagBytes

/** What an envelope is made for. It opens for that alone: not in another vault or epoch, nor for another recipient or use. */
export type EnvelopePurpose = { vault: Identifier; epoch: number } & ({ use: 'vaultKeyToDevice'; device: Identifier } | { use: 'vaultKeyToRecovery' | 'backupKeyToRecovery' })

const usages = { vaultKeyToDevice: 1, vaultKeyToRecovery: 2, backupKeyToRecovery: 3 }

function associatedData(purpose: EnvelopePurpose): Bytes {
  const recipient = purpose.use === 'vaultKeyToDevice' ? purpose.device : recoveryIdentifier
  if (purpose.use === 'vaultKeyToDevice' && recipient === recoveryIdentifier) throw new RangeError('this identifier is not that of a device')
  return concat(Uint8Array.of(version), identifierBytes(purpose.vault), u32(purpose.epoch), identifierBytes(recipient), Uint8Array.of(usages[purpose.use]))
}

function envelopeKey(shared: Secret, ephemeralPublicKey: Uint8Array, recipientKey: Uint8Array): Secret {
  try {
    return hkdfSha256(shared, ascii('qorvel/v1/seal'), keyBytes, sha256(ephemeralPublicKey, recipientKey))
  } finally {
    shared.close()
  }
}

/**
 * Seals `key` to the holder of the private part of `recipientKey`. The envelope does not tell who made it: only a signature over what
 * carries it does. The last two serve for this one envelope: only a test gives known ones.
 */
export async function sealEnvelope(
  key: Secret,
  recipientKey: Uint8Array,
  purpose: EnvelopePurpose,
  ephemeralKey: Secret = new Secret(randomBytes(keyBytes)),
  nonce: Uint8Array = randomBytes(nonceBytes),
): Promise<Bytes> {
  try {
    requireSize('a sealed key', key, keyBytes)
    const ad = associatedData(purpose)
    const ephemeral = recipientOf(ephemeralKey)
    const sealing = envelopeKey(await ephemeral.agree(recipientKey), ephemeral.publicKey, recipientKey)
    try {
      return concat(Uint8Array.of(version), ephemeral.publicKey, nonce, key.read((bytes) => aeadSeal(sealing, nonce, ad, bytes)))
    } finally {
      sealing.close()
    }
  } finally {
    ephemeralKey.close()
  }
}

/** The key inside `envelope`, which the caller closes. Refused unless it was sealed to `recipient` and for `purpose`. */
export async function openEnvelope(envelope: Uint8Array, recipient: Recipient, purpose: EnvelopePurpose): Promise<Secret> {
  if (envelope.length === 0) throw new RefusedBytes('length')
  if (envelope[0] !== version) throw new RefusedBytes('version')
  if (envelope.length !== envelopeBytes) throw new RefusedBytes('length')
  const ephemeralPublicKey = envelope.slice(1, nonceAt)
  const opening = envelopeKey(await recipient.agree(ephemeralPublicKey), ephemeralPublicKey, recipient.publicKey)
  try {
    return new Secret(aeadOpen(opening, envelope.slice(nonceAt, sealedKeyAt), associatedData(purpose), envelope.slice(sealedKeyAt)))
  } finally {
    opening.close()
  }
}
