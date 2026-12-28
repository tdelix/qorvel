import { beforeAll, expect, test } from 'vitest'
import { ascii, base64url, hex, randomBytes, type Bytes } from '../crypto/bytes.ts'
import type { Keyring } from '../crypto/keyring.ts'
import type { Check } from '../crypto/refused.ts'
import { IndexPlace } from '../shared/shared.mjs'
import { identifier, secretsLeft } from '../../tests/crypto/assert.ts'
import { firstKeyring, keyringAfter, member, start, words } from '../../tests/crypto/household.ts'
import { sealIndex, type IndexRecord } from '../../tests/crypto/index-of-source.ts'
import { openSourceIndex } from './source-index.ts'

const tv = member('1')
const name = identifier('1f'.repeat(16))
const group = { key: 'news', name: 'News', order: 4 }
const channel = { key: 'one', order: 7, name: 'FR: ONE HD', rank: 3 }
const index = { version: 1, groups: [group], channels: [channel] }

let former: Keyring
let keyring: Keyring
let stranger: Keyring
beforeAll(async () => {
  former = await start(await firstKeyring([tv], words('1'), true), words('1'))
  keyring = (await former.openNext(await keyringAfter(former, { by: tv, newKey: true }), tv.reader))!
  stranger = await start(await firstKeyring([tv], words('1')), words('1'))
})

const inBytes = (content: unknown) => new TextEncoder().encode(JSON.stringify(content))
const placeOf = (it: IndexRecord) => new IndexPlace(it.attachment_id, it.attachment_key, it.attachment_sha256, it.attachment_size, it.attachment_raw_size, it.digest, it.made_at)

type Fault = { of?: Keyring; epoch?: number; record?: Partial<IndexRecord>; change?: (sealed: Bytes) => void }
async function opened(content: Bytes, { of = keyring, epoch, record: changed, change }: Fault = {}) {
  const { sealed, record } = await sealIndex(content, name, of, epoch)
  change?.(sealed)
  return openSourceIndex(sealed, placeOf({ ...record, ...changed }), keyring)
}
const refusal = (opening: Promise<unknown>) => opening.then(() => null, (error: { check?: Check }) => error.check ?? error)

test('an index is read, what it does not say left empty and what it does not know left out', async () => {
  const full = { ...channel, key: 'two', shown: 'One', group: 'news', number: 12, country: 'FR', theme: 'news', adult: true, tvgId: 'one.fr', line: 'FR one', quality: 'HD', guide: 'g', guideChannel: 'c', later: {} }
  const { groups, channels } = await opened(inBytes({ ...index, groups: [group, { ...group, key: 'x', adult: true }], channels: [channel, full], later: 1 }))
  expect(groups).toMatchObject([{ ...group, adult: false }, { key: 'x', adult: true }])
  const none = { shown: null, group: null, number: null, country: null, theme: null, adult: false, tvgId: null, line: null, quality: null }
  const { guide: _, guideChannel: __, later: ___, ...known } = full
  expect(channels).toMatchObject([{ ...channel, ...none }, known])
})

test('its key may be wrapped under the vault key of before', async () => {
  expect((await opened(inBytes(index), { epoch: 1 })).channels).toHaveLength(1)
})

test('no key is left open, whatever comes of it', async () => {
  const { sealed, record } = await sealIndex(inBytes(index), name, keyring, 1)
  // That of the keyring itself stays, for the next one.
  const own = keyring.vaultKey.read(hex)
  for (const digest of [record.digest, base64url(randomBytes(32))]) {
    const left = await secretsLeft(() => openSourceIndex(sealed, placeOf({ ...record, digest }), keyring).catch(() => null))
    expect(left.filter((one) => one !== own)).toEqual([])
  }
})

const faults: Record<string, [Check, Fault]> = {
  'bytes changed': ['decryption', { change: (sealed) => void (sealed[40]! ^= 1) }],
  'a key of another vault key': ['decryption', {}],
  'a key that is none': ['length', { record: { attachment_key: 'AAAA' } }],
  'a key in another writing': ['content', { record: { attachment_key: '%' } }],
  'another name': ['decryption', { record: { attachment_id: '2e'.repeat(16) } }],
  'no name': ['content', { record: { attachment_id: 'one' } }],
  'another hash': ['hash', { record: { attachment_sha256: base64url(new Uint8Array(32)) } }],
  'another digest': ['hash', { record: { digest: base64url(new Uint8Array(32)) } }],
  'another size': ['padding', { record: { attachment_size: 3 } }],
  'a size that is none': ['content', { record: { attachment_size: 1.5 } }],
  'more than it says': ['content', { record: { attachment_raw_size: 3 } }],
  'more than a page can hold': ['tooLarge', { record: { attachment_raw_size: 64 * 1024 * 1024 + 1 } }],
}
test.each(Object.entries(faults))('refused: %s', async (what, [check, fault]) => {
  const of = what === 'a key of another vault key' ? stranger : keyring
  expect(await refusal(opened(inBytes(index), { ...fault, of }))).toBe(check)
})

const contents: Record<string, [Check, Bytes | object]> = {
  'no JSON': ['content', ascii('{')],
  'no UTF-8': ['content', inBytes(index).map((byte) => (byte === 0x4e ? 0xff : byte))],
  'a list': ['content', []],
  'a later version': ['version', { ...index, version: 2 }],
  'no version': ['version', { groups: [], channels: [] }],
  'no groups': ['content', { version: 1, channels: [] }],
  'no channels': ['content', { version: 1, groups: [] }],
  'a group without a name': ['content', { ...index, groups: [{ key: 'a', order: 1 }] }],
  'two groups of one key': ['content', { ...index, groups: [group, group] }],
  'two channels of one key': ['content', { ...index, channels: [channel, channel] }],
  'a channel that is null': ['content', { ...index, channels: [null] }],
  ...Object.fromEntries(
    Object.entries({ key: 1, order: -1, name: undefined, rank: 0.5, shown: null, number: '7', country: 3, adult: 1, line: {}, tvgId: 1, quality: [], group: 0, theme: false }).map(([field, value]) => [
      `a channel whose ${field} is ${JSON.stringify(value)}`,
      ['content', { ...index, channels: [{ ...channel, [field]: value }] }] as [Check, object],
    ]),
  ),
  'an order no device counts to': ['content', { ...index, channels: [{ ...channel, order: 2 ** 31 }] }],
}
test('a number below 0 is none: some providers give one, and the rest of the list is right', async () => {
  const { channels } = await opened(inBytes({ ...index, channels: [{ ...channel, number: -1 }, { ...channel, key: 'zero', number: 0 }] }))
  expect(channels.map(({ number }) => number ?? null)).toEqual([null, 0])
  expect(await refusal(opened(inBytes({ ...index, channels: [{ ...channel, number: -0.5 }] })))).toBe('content')
})

test.each(Object.entries(contents))('refused: %s', async (_, [check, content]) => {
  expect(await refusal(opened(content instanceof Uint8Array ? content : inBytes(content)))).toBe(check)
})
