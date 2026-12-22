import { openUncitedAttachment } from './attachment.ts'
import { ascii, concat, hex, readBase64url, readBlob, readU32, type Bytes } from './bytes.ts'
import { ed25519Verify, signatureBytes } from './ed25519.ts'
import { envelopeBytes, openEnvelope } from './envelope.ts'
import { identifierOf, parseIdentifier, recoveryIdentifier, type Identifier } from './identifier.ts'
import { Keyring } from './keyring.ts'
import { readCounters, type SeenCounters } from './keyring-body.ts'
import type { RecoveryKeys } from './recovery-keys.ts'
import { RefusedBytes } from './refused.ts'
import type { Secret } from './secret.ts'
import { asObject, signedJson } from './signed-json.ts'
import { recipientOf } from './x25519.ts'

const start = concat(ascii('QORVEL'), Uint8Array.of(1))
const vaultAt = start.length
const epochAt = vaultAt + 16
const attachmentAt = epochAt + 4
const envelopeAt = attachmentAt + 16
const headBytes = envelopeAt + envelopeBytes

/** What a backup holds at most, once decompressed: a TV has to read it whole. */
const mostBytes = 32 * 1_048_576

/** A backup, read and proved to come from `author`, an active device of the vault. */
export type Backup = {
  author: Identifier
  /** What `author` had seen of the journal of each device. */
  covered: Map<Identifier, SeenCounters>
  /** Records, as an entry of the journal has them, for `readRecords`. Their credentials are in clear. */
  state: unknown[]
  /** The one in force when the file was made. The caller closes it. */
  keyring: Keyring
}

/**
 * Reads the backup `file` with the 24 `words`, which stay the caller's to close. On a device that has the vault, `held` is its keyring in
 * force: the author is to be active there. On one that has none, null, only the keyring of the file tells who the author is. Nothing comes out
 * before every check passed.
 */
export async function openBackup(file: Blob, words: RecoveryKeys, held: Keyring | null): Promise<Backup> {
  const head = await readBlob(file, 0, headBytes)
  if (head.length < start.length) throw new RefusedBytes('length')
  if (hex(head.subarray(0, vaultAt)) !== hex(start)) throw new RefusedBytes('version')
  if (head.length < headBytes) throw new RefusedBytes('length')
  const vault = identifierOf(head.subarray(vaultAt, epochAt))
  if (held && held.vault !== vault) throw new RefusedBytes('vault')
  const epoch = readU32(head, epochAt)
  if (epoch === 0) throw new RefusedBytes('content')

  const fileKey = await openFileKey(head.slice(envelopeAt), words, vault, epoch)
  let content
  try {
    const place = { vault, identifier: identifierOf(head.subarray(attachmentAt, envelopeAt)) }
    content = await openUncitedAttachment(file.slice(headBytes), place, fileKey, mostBytes)
  } finally {
    fileKey.close()
  }
  if (content.length < signatureBytes) throw new RefusedBytes('content')
  const body = content.subarray(signatureBytes)
  const { author, covered, state, sealedKeyring } = readBody(body)

  const keyring = await Keyring.openFromBackup(sealedKeyring, vault, words)
  try {
    if (keyring.epoch !== epoch) throw new RefusedBytes('epoch')
    const authorKey = (held ?? keyring).signingKeyOf(author)
    if (!authorKey) throw new RefusedBytes('author')
    const signed = concat(ascii('qorvel/v1/backup'), head.subarray(vaultAt, envelopeAt), body)
    if (!ed25519Verify(authorKey, signed, content.subarray(0, signatureBytes))) throw new RefusedBytes('signature')
    return { author, covered, state, keyring }
  } catch (error) {
    keyring.close()
    throw error
  }
}

async function openFileKey(envelope: Bytes, words: RecoveryKeys, vault: Identifier, epoch: number): Promise<Secret> {
  const { privateKey } = words.sealingPair()
  try {
    return await openEnvelope(envelope, recipientOf(privateKey), { use: 'backupKeyToRecovery', vault, epoch })
  } finally {
    privateKey.close()
  }
}

function readBody(body: Uint8Array): Omit<Backup, 'keyring'> & { sealedKeyring: Bytes } {
  const content = signedJson(body)
  const author = asDevice(content['author'])
  const seen = asObject(content['covered'])
  const { state, keyring } = content
  const sealedKeyring = typeof keyring === 'string' ? readBase64url(keyring) : null
  if (!author || !seen || !Array.isArray(state) || !sealedKeyring) throw new RefusedBytes('content')
  return { author, covered: new Map(Object.entries(seen).map(readCovered)), state, sealedKeyring }
}

function readCovered([name, seen]: [string, unknown]): [Identifier, SeenCounters] {
  const device = asDevice(name)
  const counters = asObject(seen)
  if (!device || !counters) throw new RefusedBytes('content')
  return [device, readCounters(counters)]
}

/** Null for the identifier of the words too, which no device has. */
function asDevice(text: unknown): Identifier | null {
  const identifier = parseIdentifier(text)
  return identifier === recoveryIdentifier ? null : identifier
}
