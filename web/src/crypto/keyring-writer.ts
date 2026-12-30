import { aeadSeal, keyBytes, nonceBytes } from './aead.ts'
import { ascii, concat, randomBytes, u32, type Bytes } from './bytes.ts'
import { signerOf, type Signer } from './ed25519.ts'
import { sealEnvelope } from './envelope.ts'
import { identifierBytes, recoveryIdentifier, type Identifier } from './identifier.ts'
import { areEqual, haveSameKeys, type Keyring } from './keyring.ts'
import { bodyInJson, recipientsOf, type KeyringBody, type KeyringDevice } from './keyring-body.ts'
import { entryTiers, pad, tierAbove } from './padding.ts'
import type { RecoveryKeys } from './recovery-keys.ts'
import { RefusedBytes } from './refused.ts'
import { Secret } from './secret.ts'
import { wrapVaultKey } from './wrapped-key.ts'

/** Who signs a keyring: a device, or the 24 words under `recoveryIdentifier`. */
export type KeyringSigner = Signer & { identifier: Identifier; publicKey: Uint8Array }

type Options = {
  /** For the words alone: whoever made the keyring held may have chosen its key, so that another one is drawn. */
  isKeyDoubtful?: boolean
  /** For the words alone: those that take their place, under a new vault key. They sign on top, and stay the caller's to close. */
  newWords?: RecoveryKeys
  /** Known only in a test. */
  random?: (size: number) => Bytes
}

/**
 * The keyring after `held`, in which `devices` replace those of before, under a new vault key when one of them lost its place. Only who signs is checked here: whoever
 * writes it reads it with `openNext` before anyone else has it, which refuses what every device would refuse.
 */
export async function nextKeyring(held: Keyring, signer: KeyringSigner, devices: KeyringDevice[], { isKeyDoubtful = false, newWords, random = randomBytes }: Options = {}): Promise<Bytes> {
  const known = signer.identifier === recoveryIdentifier ? held.body.recovery.signingKey : held.signingKeyOf(signer.identifier)
  if (!known || !areEqual(known, signer.publicKey)) throw new RefusedBytes('author')
  const recovery = newWords?.publicKeys() ?? held.body.recovery
  if (newWords && signer.identifier !== recoveryIdentifier) throw new RefusedBytes('author')
  if (newWords && haveSameKeys(recovery, held.body.recovery)) throw new RangeError('these words are in force already')
  const revoked = (listed: KeyringDevice[]) => listed.filter(({ seen }) => seen).length
  const isNewEpoch = isKeyDoubtful || newWords !== undefined || revoked(devices) > revoked(held.body.devices)
  const epoch = held.epoch + (isNewEpoch ? 1 : 0)
  const vaultKey = new Secret(isNewEpoch ? random(keyBytes) : held.vaultKey.read((key) => key.slice()))
  try {
    const last = isNewEpoch ? [wrapVaultKey(held.vaultKey, vaultKey, held.vault, epoch, random(nonceBytes))] : []
    const body = { ...held.body, signer: signer.identifier, recovery, devices, oldKeys: [...last, ...held.body.oldKeys] }
    const head = concat(Uint8Array.of(1), identifierBytes(held.vault), u32(held.version + 1), u32(epoch), held.hash)
    const envelopes = await envelopesOf(body, vaultKey, held.vault, epoch, random)
    const nonce = random(nonceBytes)
    const inside = aeadSeal(vaultKey, nonce, concat(ascii('qorvel/v1/inside-keyring'), head), pad(bytesOf(body, epoch), entryTiers))
    const count = recipientsOf(body).size
    const unsigned = concat(head, Uint8Array.of(count >> 8, count & 255), ...envelopes, nonce, u32(inside.length), inside)
    const signed = concat(unsigned, await signer.sign(concat(ascii('qorvel/v1/keyring'), unsigned)))
    return newWords ? concat(signed, await signedByNew(newWords, signed)) : signed
  } finally {
    vaultKey.close()
  }
}

async function signedByNew(words: RecoveryKeys, signed: Bytes): Promise<Bytes> {
  const { privateKey } = words.signingPair()
  try {
    return await signerOf(privateKey).sign(concat(ascii('qorvel/v1/new-code'), signed))
  } finally {
    privateKey.close()
  }
}

async function envelopesOf(body: KeyringBody, vaultKey: Secret, vault: Identifier, epoch: number, random: (size: number) => Bytes): Promise<Bytes[]> {
  const keys = new Map(body.devices.map(({ identifier, sealingKey }) => [identifier, sealingKey]))
  const envelopes: Bytes[] = []
  for (const recipient of [...recipientsOf(body)].sort()) {
    const isWords = recipient === recoveryIdentifier
    const purpose = isWords ? ({ use: 'vaultKeyToRecovery', vault, epoch } as const) : ({ use: 'vaultKeyToDevice', vault, epoch, device: recipient } as const)
    const ephemeralKey = new Secret(random(keyBytes))
    envelopes.push(identifierBytes(recipient), await sealEnvelope(vaultKey, isWords ? body.recovery.sealingKey : keys.get(recipient)!, purpose, ephemeralKey, random(nonceBytes)))
  }
  return envelopes
}

/** What another version said is left out, of the whole, when there is no room for it all: whoever has to take a device out can always write that, whatever the devices said. */
function bytesOf(body: KeyringBody, epoch: number): Bytes {
  const written = (body: KeyringBody) => new TextEncoder().encode(JSON.stringify(bodyInJson({ epoch, body })))
  const whole = written(body)
  if (tierAbove(entryTiers, whole.length) !== undefined) return whole
  return written({ ...body, later: {}, devices: body.devices.map((device) => ({ ...device, later: {} })) })
}
