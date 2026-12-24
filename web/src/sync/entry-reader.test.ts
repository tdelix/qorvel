import { beforeAll, expect, test } from 'vitest'
import { randomBytes, type Bytes } from '../crypto/bytes.ts'
import { signerOf } from '../crypto/ed25519.ts'
import { identifierOf } from '../crypto/identifier.ts'
import { entryBody, sealEntry } from '../crypto/journal-entry.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { secret } from '../../tests/crypto/assert.ts'
import { firstKeyring, keyringAfter, member, start, vault, words, type Change, type Member } from '../../tests/crypto/household.ts'
import type { HeldCounters } from './counters.ts'
import { openEntries, type JournalWarning } from './entry-reader.ts'

const [one, two, stranger] = [member('1'), member('2'), member('3')]
const code = words('1')
let first: Keyring

beforeAll(async () => {
  first = await start(await firstKeyring([one, two], code, true), code)
})

const next = async (change: Change, previous = first) => (await previous.openNext(await keyringAfter(previous, change), one.reader))!

const entryOf = (author: Member, counter: number, under: Keyring, { epoch = under.epoch, signer = author } = {}): Promise<Bytes> =>
  sealEntry(entryBody(author.id, counter, []), { vault, identifier: identifierOf(randomBytes(16)), epoch }, under.vaultKey, signerOf(secret(signer.signingSeed)))

/** The numbers of the entries that count, null when a later keyring is needed, the epoch that is waited for, if any, and what was warned of. */
function read(entries: Bytes[], keyring: Keyring, { isKeyringLast = false, covered = new Map() as HeldCounters } = {}) {
  const warnings: JournalWarning[] = []
  const opened = openEntries(entries, { keyring, covered, isKeyringLast, warn: (warning) => warnings.push(warning) })
  const { read: counted, laterEpoch = null } = opened ?? {}
  return { counted: counted?.map(({ counter }) => counter) ?? null, ...(laterEpoch !== null && { laterEpoch }), warnings }
}

test('the entries of the household are read in their order, those of an earlier vault key included', async () => {
  const later = await next({ by: one, newKey: true })
  expect(read([await entryOf(two, 1, first), await entryOf(one, 1, later), await entryOf(two, 2, later)], later)).toEqual({ counted: [1, 1, 2], warnings: [] })
})

test('an author that the keyring does not know asks for a later one, then is left out alone', async () => {
  const entries = [await entryOf(one, 1, first), await entryOf(stranger, 7, first), await entryOf(two, 2, first)]
  expect(read(entries, first)).toEqual({ counted: null, warnings: [] })
  expect(read(entries, first, { isKeyringLast: true })).toEqual({ counted: [1, 2], warnings: ['refusedEntry'] })
})

test('so does a later vault key, then what is under it waits, for the lowest epoch of all', async () => {
  const later = await next({ by: one, newKey: true })
  const latest = await next({ by: one, newKey: true }, later)
  const entries = [await entryOf(two, 1, first), await entryOf(two, 3, latest), await entryOf(two, 2, later), await entryOf(two, 4, latest), await entryOf(one, 1, first)]
  expect(read(entries, first)).toEqual({ counted: null, warnings: [] })
  expect(read(entries, first, { isKeyringLast: true })).toEqual({ counted: [1, 1], laterEpoch: 2, warnings: [] })
})

test('what was changed, is signed by another device or is no entry is left out alone, and asks for nothing', async () => {
  const good = await entryOf(two, 1, first)
  const changed = good.map((byte, index) => (index === 60 ? byte ^ 1 : byte))
  for (const wrong of [changed, await entryOf(two, 2, first, { signer: one }), new Uint8Array(3), await entryOf(two, 2, first, { epoch: 0 })]) {
    expect(read([wrong, good], first)).toEqual({ counted: [1], warnings: ['refusedEntry'] })
  }
})

test('a revoked device counts for the numbers that were read of it, and no other', async () => {
  const revoked = await next({ by: one, revoke: [two], seen: { max: 5, gaps: [[2, 3]] } })
  const entries = await Promise.all([1, 2, 3, 4, 5, 6].map((counter) => entryOf(two, counter, first)))
  expect(read(entries, revoked)).toEqual({ counted: [1, 4, 5], warnings: ['refusedEntry', 'refusedEntry', 'refusedEntry'] })
})

test('once a snapshot stands for its entries, those of a revoked device are not read any more', async () => {
  const covered: HeldCounters = new Map([one, two].map(({ id }) => [id, { max: 2, gaps: [] }]))
  const revoked = await next({ by: one, revoke: [two], seen: { max: 5, gaps: [] } })
  const entries = [await entryOf(two, 1, first), await entryOf(two, 3, first), await entryOf(one, 1, first)]
  expect(read(entries, revoked, { covered })).toEqual({ counted: [3, 1], warnings: [] })
})
