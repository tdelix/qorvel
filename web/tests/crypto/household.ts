import { aeadSeal } from '../../src/crypto/aead.ts'
import { ascii, concat, randomBytes, u32, type Bytes } from '../../src/crypto/bytes.ts'
import { ed25519PublicKey, signerOf } from '../../src/crypto/ed25519.ts'
import { sealEnvelope } from '../../src/crypto/envelope.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import { identifierBytes, recoveryIdentifier, type Identifier } from '../../src/crypto/identifier.ts'
import { Keyring, type KeyringReader } from '../../src/crypto/keyring.ts'
import { bodyInJson, recipientsOf, type KeyringBody, type KeyringDevice, type SeenCounters } from '../../src/crypto/keyring-body.ts'
import { entryTiers, pad } from '../../src/crypto/padding.ts'
import { RecoveryKeys } from '../../src/crypto/recovery-keys.ts'
import { Secret } from '../../src/crypto/secret.ts'
import { recipientOf, x25519PublicKey } from '../../src/crypto/x25519.ts'
import { identifier, secret } from './assert.ts'

// Keyrings that the shared vectors do not have: two that come after the same one. `nextKeyring` writes none that a reader would refuse: this does.

export const vault = identifier('0b'.repeat(16))

export type Member = { id: Identifier; reader: KeyringReader; signingSeed: string; device: Omit<KeyringDevice, 'addedBy' | 'seen'> }

/** A device whose identifier and keys come from `digit`. */
export function member(digit: string): Member {
  const [id, sealingKey, signingSeed] = [identifier(`d${digit}`.repeat(16)), `a${digit}`.repeat(32), `e${digit}`.repeat(32)]
  const device = { identifier: id, name: `Device ${digit}`, platform: 'web', sealingKey: x25519PublicKey(secret(sealingKey)).slice(), signingKey: ed25519PublicKey(secret(signingSeed)).slice(), later: {} }
  return { id, reader: { identifier: id, recipient: recipientOf(secret(sealingKey)) }, signingSeed, device }
}

/** 24 words, as the 32 bytes they stand for. */
export const words = (digit: string) => `c${digit}`.repeat(32)
const wordKeys = (written: string) => {
  const keys = new RecoveryKeys(secret(written))
  const [sealing, signing] = [keys.sealingPair(), keys.signingPair()]
  return { sealingKey: sealing.publicKey.slice(), signingKey: signing.publicKey.slice(), signingPrivateKey: signing.privateKey }
}

export type Change = {
  /** A member, or the words in force. */
  by: Member | string
  revoke?: Pick<Member, 'id'>[]
  /** What was read of those that `revoke` takes out: nothing, unless told. */
  seen?: SeenCounters
  add?: Pick<Member, 'device'>[]
  newWords?: string
  /** Has the vault key change: the next of the `spares` leaves, without which only the words may change it. */
  newKey?: boolean
  /** What makes it a keyring that nobody should take. */
  fault?: { version?: number; vault?: Identifier; previousHash?: Bytes; extraRecipient?: Member }
}

/** Devices that never do anything, for a member to take one out each time it wants another vault key. */
const spareDevices = ['c', 'd', 'e'].map(member)

/** The first keyring of the household, signed by its words. `hasSpares` when one of its devices is to change the vault key. */
export function firstKeyring(members: Member[], itsWords: string, hasSpares = false): Promise<Bytes> {
  const { sealingKey, signingKey } = wordKeys(itsWords)
  const devices = [...members, ...(hasSpares ? spareDevices : [])].map(({ device }) => ({ ...device, addedBy: recoveryIdentifier, seen: null }))
  const body = { signer: recoveryIdentifier, devices, recovery: { sealingKey, signingKey }, oldKeys: [], later: {} }
  return write({ vault, version: 1, epoch: 1, previousHash: new Uint8Array(32) }, body, new Secret(randomBytes(32)), [wordKeys(itsWords).signingPrivateKey])
}

export const start = async (sealed: Bytes, itsWords: string): Promise<Keyring> => Keyring.openWithWords(sealed, vault, new RecoveryKeys(secret(itsWords)))

/** The keyring that comes after `previous`. */
export async function keyringAfter(previous: Keyring, { by, revoke = [], seen = { max: 0, gaps: [] }, add = [], newWords, newKey = false, fault = {} }: Change): Promise<Bytes> {
  const signer = typeof by === 'string' ? recoveryIdentifier : by.id
  const isRenewed = newKey || revoke.length > 0 || newWords !== undefined
  const epoch = previous.epoch + (isRenewed ? 1 : 0)
  const spare = newKey ? previous.body.devices.find(({ identifier, seen }) => !seen && spareDevices.some(({ id }) => id === identifier))?.identifier : undefined
  const former = previous.vaultKey.read((key) => key.slice())
  const vaultKey = new Secret(isRenewed ? randomBytes(32) : former)
  const nonce = randomBytes(24)
  const chained = concat(ascii('qorvel/v1/vk-chain'), identifierBytes(previous.vault), u32(epoch), u32(epoch - 1))
  const recovery = newWords ? (({ sealingKey, signingKey }) => ({ sealingKey, signingKey }))(wordKeys(newWords)) : previous.body.recovery
  const body: KeyringBody = {
    signer,
    devices: [
      ...previous.body.devices.map((device) => (revoke.some(({ id }) => id === device.identifier) ? { ...device, seen } : device.identifier === spare ? { ...device, seen: { max: 0, gaps: [] } } : device)),
      ...add.map(({ device }) => ({ ...device, addedBy: signer, seen: null })),
    ],
    recovery,
    oldKeys: isRenewed ? [concat(nonce, aeadSeal(vaultKey, nonce, chained, former)), ...previous.body.oldKeys] : previous.body.oldKeys,
    later: previous.body.later,
  }
  const head = { vault: fault.vault ?? previous.vault, version: fault.version ?? previous.version + 1, epoch, previousHash: fault.previousHash ?? previous.hash }
  const seeds = [typeof by === 'string' ? wordKeys(by).signingPrivateKey : secret(by.signingSeed), ...(newWords ? [wordKeys(newWords).signingPrivateKey] : [])]
  return write(head, body, vaultKey, seeds, fault.extraRecipient)
}

type Head = { vault: Identifier; version: number; epoch: number; previousHash: Bytes }

async function write(head: Head, body: KeyringBody, vaultKey: Secret, seeds: Secret[], extra?: Member): Promise<Bytes> {
  const { vault, epoch } = head
  const recipients = [...recipientsOf(body), ...(extra ? [extra.id] : [])].sort()
  const devices = [...body.devices, ...(extra ? [extra.device] : [])]
  const envelopes: Bytes[] = []
  for (const device of recipients) {
    const isWords = device === recoveryIdentifier
    const key = isWords ? body.recovery.sealingKey : devices.find(({ identifier }) => identifier === device)!.sealingKey
    envelopes.push(identifierBytes(device), await sealEnvelope(vaultKey, key, isWords ? { use: 'vaultKeyToRecovery', vault, epoch } : { use: 'vaultKeyToDevice', vault, epoch, device }))
  }
  const visible = concat(Uint8Array.of(1), identifierBytes(vault), u32(head.version), u32(epoch), head.previousHash)
  const nonce = randomBytes(24)
  const padded = pad(new TextEncoder().encode(JSON.stringify(bodyInJson({ epoch, body }))), entryTiers)
  const inside = aeadSeal(vaultKey, nonce, concat(ascii('qorvel/v1/inside-keyring'), visible), padded)
  let sealed = concat(visible, Uint8Array.of(0, recipients.length), ...envelopes, nonce, u32(inside.length), inside)
  for (const [index, seed] of seeds.entries()) {
    const label = index === 0 ? 'qorvel/v1/keyring' : 'qorvel/v1/new-code'
    sealed = concat(sealed, await signerOf(seed).sign(concat(ascii(label), sealed)))
  }
  return sealed
}

/**
 * What the storage takes for a keyring, and no device does: it follows `previous`, and names `recipients`. The first byte of its envelopes, that the storage does not
 * look at, may claim another format.
 */
export function noiseAfter(previous: Bytes, recipients: Identifier[], envelopeFormat = 1): Bytes {
  const read = new DataView(previous.buffer, previous.byteOffset)
  const head = concat(Uint8Array.of(1), previous.subarray(1, 17), u32(read.getUint32(17) + 1), u32(read.getUint32(21)), sha256(previous))
  const envelopes = [...recipients].sort().flatMap((recipient) => [identifierBytes(recipient), Uint8Array.of(envelopeFormat), randomBytes(104)])
  return concat(head, Uint8Array.of(recipients.length >> 8, recipients.length & 255), ...envelopes, randomBytes(24), u32(272), randomBytes(272 + 64))
}
