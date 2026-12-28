import { beforeEach, expect, test } from 'vitest'
import { hex, type Bytes } from '../crypto/bytes.ts'
import { signerOf } from '../crypto/ed25519.ts'
import { entryBody, entryEpoch, openEntry, sealEntry } from '../crypto/journal-entry.ts'
import type { KeptKeyring, Keyring } from '../crypto/keyring.ts'
import { bytes, group, identifier, secret } from '../../tests/crypto/assert.ts'
import { firstKeyring, keyringAfter, member, start, words, type Change } from '../../tests/crypto/household.ts'
import { heldAt, keptUpTo, tv } from '../../tests/crypto/keyring.ts'
import { sendEntries, type Outgoing } from './entry-sender.ts'
import { StorageUnreachable } from './storage.ts'
import type { HeldKeyring } from './vault-storage.ts'

const life = group('keyring').map(({ sealed }) => bytes(sealed))
const epochs = [1, 1, 2, 3, 3]
const signer = signerOf(secret(group('keyring')[1]!.signerSeed))
let version: number
let stored: string[]
let sent: string[][]
/** Runs as a batch arrives, before it is looked at. */
let arriving: () => void
/** Runs once it is dealt with: an answer may be lost there. */
let leaving: () => void
let kept: string[]
let read: number[]
let held: Keyring
let accepted: KeptKeyring[]

/** Refuses what the server does, the way `append` says it. */
const storage = {
  keyring: async () => new Uint8Array(life[version - 1]!),
  keyringVersion: async (wanted: number) => (wanted <= version ? new Uint8Array(life[wanted - 1]!) : null),
  append: async (keyring: HeldKeyring, entries: Bytes[], { isAgain = false } = {}) => {
    if (!isAgain && hex(keyring.bytes) !== hex(life[version - 1]!)) return false
    const batch = entries.map(hex)
    sent.push(batch)
    arriving()
    const fresh = batch.filter((entry) => !stored.includes(entry))
    if (entries.some((entry) => fresh.includes(hex(entry)) && entryEpoch(entry) < epochs[version - 1]!)) return false
    stored.push(...fresh)
    leaving()
    return true
  },
}

const outgoing: Outgoing = {
  reader: tv(),
  signer,
  kept: async () => accepted,
  hold: async (taken) => {
    accepted.push(...taken)
    held = taken.at(-1)!
  },
  catchUp: async (keyring, entries) => {
    read.push(keyring.version)
    return entries.filter((entry) => !stored.includes(hex(entry)))
  },
  replace: async (former, next) => void (kept = kept.map((entry) => hex(next[former.map(hex).indexOf(entry)] ?? bytes(entry)))),
}

const entry = (counter: number): Promise<Bytes> =>
  sealEntry(entryBody(tv().identifier, counter, [{ record: `r${counter}` }]), { vault: held.vault, identifier: identifier(`0${counter}`.repeat(16)), epoch: held.epoch }, held.vaultKey, signer)
const opened = (sealed: string) => openEntry(bytes(sealed), held.vault, held.vaultKey, (name) => held.signingKeyOf(name))
const send = (again?: { isAgain: boolean }) => sendEntries(storage, held, kept.map(bytes), outgoing, again)

beforeEach(async () => {
  ;[version, stored, sent, read] = [2, [], [], []]
  arriving = leaving = () => {}
  ;[held, accepted] = [await heldAt(2), await keptUpTo(2)]
  kept = (await Promise.all([1, 2].map(entry))).map(hex)
})

test('the vectors are of the epochs that these tests count on', async () => {
  expect(await Promise.all([1, 2, 3, 4, 5].map(async (each) => (await heldAt(each)).epoch))).toEqual(epochs)
})

test('entries go as they are while the key is the same', async () => {
  await send()
  expect(stored).toEqual(kept)
  expect(read).toEqual([])
})

test('a key that changes between the reading of the keyring and the sending has them sealed again, once the journal is read', async () => {
  const former = kept
  arriving = () => (version = 4)
  await send()
  expect(sent).toHaveLength(2)
  expect(read).toEqual([4])
  expect(stored).toEqual(kept)
  expect(stored.some((each) => former.includes(each))).toBe(false)
  expect(stored.map((each) => opened(each)).map(({ counter, epoch }) => [counter, epoch])).toEqual([[1, 3], [2, 3]])
  expect(stored.map((each) => opened(each).identifier)).not.toContain(identifier('01'.repeat(16)))
})

test('an answer that was lost is asked for again with the same bytes, whatever the key became', async () => {
  leaving = () => {
    version = 4
    throw new StorageUnreachable()
  }
  await expect(send()).rejects.toThrow(StorageUnreachable)
  leaving = () => {}
  // The page was closed and opened meanwhile, and follows the keyring first.
  ;[held, accepted] = [await heldAt(4), await keptUpTo(4)]
  await send({ isAgain: true })
  expect(sent).toEqual([kept, kept])
  expect(stored).toEqual(kept)
})

test('what was never stored is sealed again only once the storage says so', async () => {
  const former = kept
  version = 4
  await send({ isAgain: true })
  expect(sent).toHaveLength(2)
  expect(sent[0]).toEqual(former)
  expect(stored).toEqual(kept)
  expect(stored).toHaveLength(2)
})

test('what the journal has already is not sent again', async () => {
  arriving = () => {
    if (sent.length === 1) stored.push(kept[0]!)
    version = 4
  }
  await send()
  expect(sent[1]).toHaveLength(1)
  expect(opened(sent[1]![0]!).counter).toBe(2)
})

test('it is given up when the key keeps changing, or when the keyring does not follow', async () => {
  const change = [3, 4, 4]
  storage.append = ((append) => async (...given: Parameters<typeof append>) => {
    if (change.length === 0) return append(...given)
    version = change.shift()!
    return false
  })(storage.append)
  await expect(send()).rejects.toMatchObject({ name: 'EntriesNotSent', reason: 'tries' })
  expect(stored).toEqual([])
  version = 1
  ;[held, accepted] = [await heldAt(2), await keptUpTo(2)]
  await expect(send()).rejects.toMatchObject({ name: 'EntriesNotSent', reason: 'keyring' })
  expect(stored).toEqual([])
})

test('another branch that wins stops the sending, and changes nothing here: an entry of this one would be of the right epoch and under the wrong key', async () => {
  const one = member('1')
  const code = words('1')
  const first = await firstKeyring([one, member('2')], code, true)
  const common = await start(first, code)
  const change = async (by: Change['by']) => keyringAfter(common, { by, newKey: true })
  const [ours, theirs] = [await change(member('2')), await change(code)]
  const mine = (await common.openNext(ours, one.reader))!
  const waiting = [await sealEntry(entryBody(one.id, 1, [{ record: 'r' }]), { vault: mine.vault, identifier: identifier('01'.repeat(16)), epoch: 2 }, mine.vaultKey, signerOf(secret(one.signingSeed)))]
  const given: string[] = []
  const elsewhere = {
    keyring: async () => new Uint8Array(theirs),
    keyringVersion: async (wanted: number) => new Uint8Array(wanted === 1 ? first : theirs),
    append: async () => (given.push('sent'), false),
  }
  const untouched = { reader: one.reader, signer, kept: async () => [common, mine], hold: async () => void given.push('held'), catchUp: async (_: Keyring, entries: Bytes[]) => entries, replace: async () => void given.push('replaced') }
  await expect(sendEntries(elsewhere, mine, waiting, untouched)).rejects.toMatchObject({ name: 'EntriesNotSent', reason: 'branch' })
  expect(given).toEqual(['sent'])
})
