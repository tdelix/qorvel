import { keyBytes } from './aead.ts'
import { base64url, hex, readBase64url, type Bytes } from './bytes.ts'
import { parseIdentifier, recoveryIdentifier, type Identifier } from './identifier.ts'
import { isShown } from './pairing.ts'
import { RefusedBytes } from './refused.ts'
import { asInteger, asObject, signedJson, withIntegersOnly, type JsonObject } from './signed-json.ts'
import { wrappedKeyBytes } from './wrapped-key.ts'
import { isLowOrder } from './x25519.ts'

/** The counters of an author that the one who revoked it had seen: from 1 to `max`, but those of the gaps. No other counts from then on. */
export type SeenCounters = { max: number; gaps: [first: number, last: number][] }

export type KeyringDevice = {
  identifier: Identifier
  name: string
  platform: string
  /** X25519. */
  sealingKey: Bytes
  /** Ed25519. */
  signingKey: Bytes
  /** `recoveryIdentifier` when the 24 words did. */
  addedBy: Identifier
  /** What makes it revoked, null for an active one. */
  seen: SeenCounters | null
  /** What another version said of it and this one does not know. Whoever writes the next keyring copies it as it is; it proves nothing. */
  later: JsonObject
}

/** The public keys of the 24 words. */
export type RecoveryPublicKeys = Pick<KeyringDevice, 'sealingKey' | 'signingKey'>

/** The private part of a keyring. */
export type KeyringBody = {
  signer: Identifier
  devices: KeyringDevice[]
  recovery: RecoveryPublicKeys
  /** Every earlier vault key, the latest first, each wrapped under the next one. */
  oldKeys: Bytes[]
  /** As that of a device, for the whole vault. */
  later: JsonObject
}

const laterBytes = 1024
/** Active and revoked. With what the names, the gaps and `laterBytes` take at most, one more revocation always has room, and one more change of the words. */
const mostDevices = 256
/** Above this, only the 24 words add a device: none can take the place that they need to let one in and to take another one out. */
export const mostDevicesByDevice = mostDevices / 2
const mostGaps = 32
const bodyFields = ['signer', 'devices', 'recovery', 'oldKeys']
const deviceFields = ['id', 'name', 'platform', 'x25519', 'ed25519', 'state', 'addedBy', 'seen']

/** The devices that open it, and the 24 words. */
export const recipientsOf = ({ devices }: KeyringBody): Set<Identifier> => new Set([...devices.filter(({ seen }) => !seen).map(({ identifier }) => identifier), recoveryIdentifier])

/** Refused unless `bytes` are the private part of a keyring of `epoch`, whoever wrote it. */
export function readKeyringBody(bytes: Uint8Array, epoch: number): KeyringBody {
  const signed = signedJson(bytes)
  const { signer, devices, recovery, oldKeys } = signed
  const content = needed(asObject(withIntegersOnly(signed)))
  const listed = list(content['devices'])
  const words = needed(asObject(recovery))
  const wrapped = list(oldKeys).map((value) => needed(asObject(value)))
  // From the epoch before down to 1.
  if (wrapped.length !== epoch - 1 || wrapped.some((old, index) => asInteger(old['epoch']) !== epoch - 1 - index)) refuse()
  const body = {
    signer: deviceOrRecovery(signer),
    devices: list(devices).map((value, index) => readDevice(needed(asObject(value)), needed(asObject(listed[index])))),
    recovery: { sealingKey: binary(words['x25519'], keyBytes), signingKey: binary(words['ed25519'], keyBytes) },
    oldKeys: wrapped.map((old) => binary(old['wrapped'], wrappedKeyBytes)),
    later: laterOf(content, bodyFields),
  }
  if (!isSound(body)) refuse()
  return body
}

/** What holds for a keyring on its own. A key to which nothing can be sealed would stop whoever writes the next one. */
function isSound({ devices, recovery }: KeyringBody): boolean {
  const identifiers = devices.map(({ identifier }) => identifier)
  const keys = devices.flatMap(({ sealingKey, signingKey }) => [hex(sealingKey), hex(signingKey)])
  const areDistinct = (values: string[]) => new Set(values).size === values.length
  const areUsable = ![...devices, recovery].some(({ sealingKey }) => isLowOrder(sealingKey))
  return devices.some(({ seen }) => !seen) && !identifiers.includes(recoveryIdentifier) && areDistinct(identifiers) && areDistinct(keys) && areUsable && devices.length <= mostDevices && devices.every(isShort)
}

/** What a device says of itself, or another one of it, takes no more room than it needs. */
const isShort = ({ name, platform, seen }: KeyringDevice): boolean => isShown(name) && isShown(platform) && (seen?.gaps.length ?? 0) <= mostGaps

function readDevice(device: JsonObject, content: JsonObject): KeyringDevice {
  const { state, seen } = device
  // An active device has no such field at all.
  if (state !== 'revoked' && (state !== 'active' || seen !== undefined)) refuse()
  return {
    identifier: needed(parseIdentifier(device['id'])),
    name: string(device['name']),
    platform: string(device['platform']),
    sealingKey: binary(device['x25519'], keyBytes),
    signingKey: binary(device['ed25519'], keyBytes),
    addedBy: deviceOrRecovery(device['addedBy']),
    seen: state === 'revoked' ? readCounters(needed(asObject(seen))) : null,
    later: laterOf(content, deviceFields),
  }
}

/**
 * The fields that are none of `known`, for whoever writes the next keyring. None of them when they take more than `laterBytes`: a device would otherwise
 * fill the keyring until nobody could revoke it any more.
 */
function laterOf(object: JsonObject, known: string[]): JsonObject {
  const fields = Object.fromEntries(Object.entries(object).filter(([name]) => !known.includes(name)))
  return new TextEncoder().encode(JSON.stringify(fields)).length > laterBytes ? {} : fields
}

/** Gaps are in order and never touch, and the highest counter was seen: some counters have one text. */
export function readCounters(counters: JsonObject): SeenCounters {
  const max = needed(asInteger(counters['max']))
  // As if a gap ended there: 0 counts nothing, and the first gap may start at 1.
  let last = -1
  const gaps = list(counters['gaps']).map((value): [number, number] => {
    const ends = list(value).map((end) => needed(asInteger(end)))
    const [start, end] = ends as [number, number]
    if (ends.length !== 2 || start <= last + 1 || end < start || end >= max) refuse()
    last = end
    return [start, end]
  })
  return { max, gaps }
}

/** What someone had seen of the journal of each device, no device having the identifier of the words. */
export function readCovered(value: unknown): Map<Identifier, SeenCounters> {
  return new Map(Object.entries(needed(asObject(value))).map(([name, seen]) => [needed(asDevice(name)), readCounters(needed(asObject(seen)))]))
}

/** The identifier of a device, null for anything else. */
export function asDevice(text: unknown): Identifier | null {
  const identifier = parseIdentifier(text)
  return identifier === recoveryIdentifier ? null : identifier
}

function refuse(): never {
  throw new RefusedBytes('content')
}

/** `device` once it lost its place. The first gaps alone are written: what comes after the last of them does not count, rather than count what was never seen. */
export function revoked(device: KeyringDevice, { max, gaps }: SeenCounters): KeyringDevice {
  const next = gaps[mostGaps]
  return { ...device, seen: next ? { max: next[0] - 1, gaps: gaps.slice(0, mostGaps) } : { max, gaps } }
}

const inWords = (name: Identifier): string => (name === recoveryIdentifier ? 'recovery' : name)

/** What `readKeyringBody` reads, in the order that every device writes it. */
export const bodyInJson = ({ epoch, body: { signer, devices, recovery, oldKeys, later } }: { epoch: number; body: KeyringBody }) => ({
  signer: inWords(signer),
  devices: devices.map(({ identifier: id, name, platform, sealingKey, signingKey, addedBy, seen, later }) => ({
    ...{ id, name, platform, x25519: base64url(sealingKey), ed25519: base64url(signingKey), state: seen ? 'revoked' : 'active', addedBy: inWords(addedBy) },
    ...(seen && { seen: { max: seen.max, gaps: seen.gaps } }),
    ...later,
  })),
  recovery: { x25519: base64url(recovery.sealingKey), ed25519: base64url(recovery.signingKey) },
  oldKeys: oldKeys.map((wrapped, index) => ({ epoch: epoch - 1 - index, wrapped: base64url(wrapped) })),
  ...later,
})

const needed = <Value>(value: Value | null): Value => value ?? refuse()
const list = (value: unknown): unknown[] => (Array.isArray(value) ? value : refuse())
const string = (value: unknown): string => (typeof value === 'string' ? value : refuse())
const binary = (value: unknown, size: number): Bytes => {
  const bytes = needed(readBase64url(string(value)))
  return bytes.length === size ? bytes : refuse()
}

/** 16 zero bytes are never written: the word stands for them. */
function deviceOrRecovery(value: unknown): Identifier {
  if (value === 'recovery') return recoveryIdentifier
  return needed(asDevice(value))
}
