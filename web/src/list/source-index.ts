import { openAttachment } from '../crypto/attachment.ts'
import { readBase64url, type Bytes } from '../crypto/bytes.ts'
import { sha256 } from '../crypto/hash.ts'
import { parseIdentifier, type Identifier } from '../crypto/identifier.ts'
import { areEqual, type Keyring } from '../crypto/keyring.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import type { Secret } from '../crypto/secret.ts'
import { unwrapFileKey } from '../crypto/wrapped-key.ts'
import { SourceChannel, SourceGroup, type IndexPlace } from '../shared/shared.mjs'

/** What a source delivers, as a device that refreshes it published it. */
export type SourceIndex = { groups: SourceGroup[]; channels: SourceChannel[] }

const version = 1
/** Some 200 000 channels: a page has to hold the text and what is read of it at once. */
const mostRawBytes = 64 * 1024 * 1024

/** What `place` names, as the storage knows it. */
export function attachmentOf({ attachment }: IndexPlace): Identifier {
  return parseIdentifier(attachment) ?? refuse()
}

/** The index inside `sealed`, which `place` cites. Refused whole if anything of it is not as spec/sync/index-v1.md says. */
export async function openSourceIndex(sealed: Uint8Array, place: IndexPlace, keyring: Keyring): Promise<SourceIndex> {
  const { size, rawSize } = place
  if (!isPosition(size) || !isPosition(rawSize)) refuse()
  if (rawSize > mostRawBytes) throw new RefusedBytes('tooLarge')
  const where = { vault: keyring.vault, identifier: attachmentOf(place) }
  const facts = { sha256: bytesOf(place.sha256), size, rawSize }
  const fileKey = fileKeyOf(bytesOf(place.key), where, keyring)
  let content: Bytes
  try {
    content = await openAttachment(sealed, where, fileKey, facts)
  } finally {
    fileKey.close()
  }
  if (!areEqual(sha256(content), bytesOf(place.digest))) throw new RefusedBytes('hash')
  return read(content)
}

/** The vault key may have changed while the index was on its way: the key of its file is then wrapped under a former one. */
function fileKeyOf(wrapped: Bytes, where: { vault: Identifier; identifier: Identifier }, keyring: Keyring): Secret {
  for (let epoch = keyring.epoch; ; epoch--) {
    const vaultKey = keyring.vaultKeyOf(epoch)
    if (!vaultKey) throw new RefusedBytes('decryption')
    try {
      return unwrapFileKey(wrapped, vaultKey, where, epoch)
    } catch (error) {
      if (!(error instanceof RefusedBytes && error.check === 'decryption')) throw error
    } finally {
      vaultKey.close()
    }
  }
}

function read(content: Bytes): SourceIndex {
  let given: unknown
  try {
    given = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(content))
  } catch {
    refuse()
  }
  const index = fieldsOf(given)
  if (index['version'] !== version) throw new RefusedBytes('version')
  const { groups, channels } = index
  if (!Array.isArray(groups) || !Array.isArray(channels)) refuse()
  return { groups: distinct(groups.map(readGroup)), channels: distinct(channels.map(readChannel)) }
}

const readGroup = (given: unknown): SourceGroup => {
  const { key, name, order, adult } = fieldsOf(given)
  return new SourceGroup(string(key), string(name), whole(order), flag(adult))
}

const readChannel = (given: unknown): SourceChannel => {
  const of = fieldsOf(given)
  return new SourceChannel(
    string(of['key']),
    whole(of['order']),
    string(of['name']),
    optional(string, of['shown']),
    optional(string, of['group']),
    optional(numberOf, of['number']),
    optional(string, of['country']),
    optional(string, of['theme']),
    flag(of['adult']),
    optional(string, of['tvgId']),
    optional(string, of['line']),
    whole(of['rank']),
    optional(string, of['quality']),
  )
}

/** The key is what the records of the user name: two of one key would take the place of each other. */
function distinct<Item extends { key: string }>(items: Item[]): Item[] {
  if (new Set(items.map(({ key }) => key)).size !== items.length) refuse()
  return items
}

const fieldsOf = (given: unknown): Record<string, unknown> => (typeof given === 'object' && given !== null && !Array.isArray(given) ? (given as Record<string, unknown>) : refuse())
const string = (given: unknown): string => (typeof given === 'string' ? given : refuse())
/** What the merge counts with is no larger. */
const whole = (given: unknown): number => (isPosition(given) && given <= 0x7fff_ffff ? given : refuse())
/** Some providers give one below 0, which is none. */
const numberOf = (given: unknown): number | null => (Number.isSafeInteger(given) && (given as number) < 0 ? null : whole(given))
/** A field without a value is absent, never null. */
const optional = <Value>(as: (given: unknown) => Value | null, given: unknown): Value | null => (given === undefined ? null : as(given))
const flag = (given: unknown): boolean => (given === undefined ? false : typeof given === 'boolean' ? given : refuse())
const bytesOf = (written: string): Bytes => readBase64url(written) ?? refuse()
const isPosition = (given: unknown): given is number => Number.isSafeInteger(given) && (given as number) >= 0

function refuse(): never {
  throw new RefusedBytes('content')
}
