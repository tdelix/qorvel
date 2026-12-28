import { beforeAll, describe, expect, test } from 'vitest'
import { ascii, hex, type Bytes } from '../crypto/bytes.ts'
import { signerOf } from '../crypto/ed25519.ts'
import { sha256 } from '../crypto/hash.ts'
import { entryBody, openEntry, sealEntry, sealEntryAgain } from '../crypto/journal-entry.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { bytes, group, identifier, refused, secret, secretsLeft } from '../../tests/crypto/assert.ts'
import { firstKeyring, keyringAfter, member, start, words, type Change, type Member } from '../../tests/crypto/household.ts'
import { heldAt, keptUpTo, tv } from '../../tests/crypto/keyring.ts'
import { followKeyring, type Followed, type Holding } from './keyring-follower.ts'

const [one, two, three] = [member('1'), member('2'), member('3')]
const [code, otherCode] = [words('1'), words('2')]
const life = group('keyring').map(({ sealed }) => bytes(sealed))
/** A storage that has the versions given, the last one in force. */
const holding = (...versions: (Uint8Array | null)[]) => {
  const asked: number[] = []
  const get = (version: number) => versions[version - 1] ?? null
  return {
    asked,
    keyring: async () => new Uint8Array(versions.at(-1)!),
    keyringVersion: async (version: number) => {
      asked.push(version)
      const found = get(version)
      return found && new Uint8Array(found)
    },
  }
}

const holdingOf = async (version: number): Promise<Holding> => ({ held: await heldAt(version), kept: await keptUpTo(version), reader: tv() })

test('the keyring in force is known by its bytes, and nothing more is asked', async () => {
  const holding3 = await holdingOf(3)
  const storage = holding(...life.slice(0, 3))
  expect(await followKeyring(storage, holding3)).toEqual({ keyring: holding3.held, taken: [], common: 3, issue: null })
  expect(storage.asked).toEqual([])
})

test('every version up to the one in force is read in turn, and given to be kept', async () => {
  const from = await holdingOf(1)
  const storage = holding(...life)
  let followed: Followed
  const left = await secretsLeft(async () => void (followed = await followKeyring(storage, from)))
  const { keyring, taken, common, issue } = followed!
  expect([keyring.version, keyring.epoch, common, issue]).toEqual([5, 3, 1, null])
  expect(taken.map(({ version }) => version)).toEqual([2, 3, 4, 5])
  expect(taken.at(-1)).toBe(keyring)
  expect(left, 'the key of a version on the way').not.toContain(group('keyring')[2]!.vaultKey)
  // The last one is the one in force: it was given already.
  expect(storage.asked).toEqual([2, 3, 4])
  // The one held stays open, for its caller.
  expect(from.held.vaultKey.read((key) => key.length)).toBe(32)
})

test('what cannot be read stops it at the last one that can, and says so', async () => {
  const other = life[3]!.slice()
  other[100]! ^= 1
  for (const [name, storage, last, kind] of [
    ['older than the one held', holding(life[0]!), 2, 'earlier'],
    ['changed after an older one', holding(life[0]!, other), 2, 'unreadable'],
    ['a version is missing', holding(...life.slice(0, 3), null, life[4]!), 3, 'unreadable'],
    ['one was changed', holding(...life.slice(0, 3), other), 3, 'unreadable'],
    ['no keyring at all', holding(...life.slice(0, 3), ascii('nothing')), 2, 'unreadable'],
    ['not one of this vault', holding(await firstKeyring([one], code)), 2, 'unreadable'],
  ] as const) {
    const { keyring, taken, common, issue } = await followKeyring(storage, await holdingOf(2))
    expect([keyring.version, taken.length, common, issue], name).toEqual([last, last - 2, 2, { kind }])
  }
})

test('a storage that stops answering on the way leaves no key behind', async () => {
  const from = await holdingOf(1)
  const storage = holding(...life)
  const failing = { ...storage, keyringVersion: async (version: number) => (version === 4 ? Promise.reject(new Error('away')) : storage.keyringVersion(version)) }
  const left = await secretsLeft(() => followKeyring(failing, from).then(() => 'followed', (error: Error) => expect(error.message).toBe('away')))
  const own = [from.held.vaultKey.read(hex), group('keyring')[0]!.readers.find(({ id }) => id === tv().identifier)!.x25519Private]
  expect(left.filter((one) => !own.includes(one))).toEqual([])
})

/** What `who` holds and keeps after the keyrings `written`, the first one included. */
async function holdingAs(who: Member, written: Bytes[]): Promise<Holding> {
  const kept = [await start(written[0]!, code)]
  for (const sealed of written.slice(1)) kept.push((await kept.at(-1)!.openNext(sealed, who.reader))!)
  return { held: kept.at(-1)!, kept, reader: who.reader }
}

describe('two branches', () => {
  let first: Bytes
  let common: Keyring
  const after = (change: Change) => keyringAfter(common, change)
  /** Two keyrings that `ours` and `theirs` give, of which neither revokes anyone: the one of the smaller hash first. */
  const byHash = async (ours: Member, theirs: Member) => {
    const both = [{ by: ours, sealed: await after({ by: ours }) }, { by: theirs, sealed: await after({ by: theirs }) }]
    return both.sort((a, b) => (hex(sha256(a.sealed)) < hex(sha256(b.sealed)) ? -1 : 1))
  }
  const follow = async (ours: Bytes[], theirs: Bytes[], allowed?: Uint8Array) => followKeyring(holding(first, ...theirs), { ...(await holdingAs(one, [first, ...ours])), ...(allowed && { allowed }) })

  beforeAll(async () => {
    first = await firstKeyring([one, two, three], code, true)
    common = await start(first, code)
  })

  test('the one that wins is given whole, in the place of what came after the last keyring in common', async () => {
    const [smaller, larger] = await byHash(two, three)
    const next = await keyringAfter(await (await common.openNext(smaller!.sealed, one.reader))!, { by: three, newKey: true })
    const { keyring, taken, common: from, issue } = await follow([larger!.sealed], [smaller!.sealed, next])
    expect([keyring.version, taken.map(({ bytes }) => hex(bytes)), from, issue]).toEqual([3, [hex(smaller!.sealed), hex(next)], 1, null])
    expect(keyring.vaultKey.read((key) => key.length)).toBe(32)
  })

  test('the words win over a device, and whoever takes the author of the other out wins', async () => {
    expect(await follow([await after({ by: two })], [await after({ by: code })])).toMatchObject({ common: 1, issue: null })
    expect(await follow([await after({ by: two })], [await after({ by: three, revoke: [two] })])).toMatchObject({ common: 1, issue: null })
  })

  test('the storage has another one in force than the one that wins: only the words put that one there', async () => {
    const [smaller, larger] = await byHash(two, three)
    for (const [name, ours, theirs] of [
      ['the smaller hash is here', smaller!.sealed, larger!.sealed],
      ['the words are here', await after({ by: code }), await after({ by: two })],
      ['its author was taken out here', await after({ by: three, revoke: [two] }), await after({ by: two })],
      ['each took the other out', await after({ by: two, revoke: [three] }), await after({ by: three, revoke: [two] })],
      ['other words here', await after({ by: code, newWords: otherCode }), await after({ by: code })],
      ['other words there', await after({ by: two }), await after({ by: code, newWords: otherCode })],
    ] as const) {
      const followed = await follow([ours], [theirs])
      expect([hex(followed.keyring.bytes), followed.taken, followed.common, followed.issue], name).toEqual([hex(ours), [], 2, { kind: 'wordsNeeded' }])
    }
  })

  test('a device that lost its place hears who did it, whether it had changed anything or not', async () => {
    const out = await after({ by: two, revoke: [one] })
    for (const ours of [[], [await after({ by: one })]]) expect((await follow(ours, [out])).issue).toEqual({ kind: 'leftOut', devices: [two.id] })
    expect((await follow([], [await after({ by: code, revoke: [one] })])).issue, 'the words name nobody').toEqual({ kind: 'leftOut', devices: [] })
    // What came before is taken all the same.
    const before = await after({ by: three })
    const then = await keyringAfter((await common.openNext(before, one.reader))!, { by: two, revoke: [one] })
    const { keyring, taken, issue } = await follow([], [before, then])
    expect([keyring.version, taken.length, issue]).toEqual([2, 1, { kind: 'leftOut', devices: [two.id] }])
  })

  test('a device known as taken out does not come back unless the user said so of that very keyring', async () => {
    const ours = await after({ by: two, revoke: [three] })
    const theirs = await after({ by: code })
    const hash = sha256(theirs)
    for (const allowed of [undefined, sha256(ours)]) expect(await follow([ours], [theirs], allowed)).toMatchObject({ taken: [], common: 2, issue: { kind: 'returned', devices: [three.id], hash } })
    expect(await follow([ours], [theirs], hash)).toMatchObject({ common: 1, issue: null })
  })

  test('a branch that does not hold, or is not whole, is never taken', async () => {
    const [ours, good] = [await after({ by: two }), await after({ by: code })]
    const next = await keyringAfter((await common.openNext(good, one.reader))!, { by: code })
    const torn = good.slice()
    torn[torn.length - 1]! ^= 1
    expect((await follow([ours], [torn])).issue, 'a signature').toEqual({ kind: 'unreadable' })
    const partial = holding(first, null, next)
    expect((await followKeyring(partial, await holdingAs(one, [first, ours]))).issue, 'one is missing').toEqual({ kind: 'unreadable' })
    const elsewhere = holding(await firstKeyring([one, two, three], code), good)
    expect((await followKeyring(elsewhere, await holdingAs(one, [first, ours]))).issue, 'not even the first one in common').toEqual({ kind: 'unreadable' })
  })

  test('what is kept here has to hold too: it is refused, not left out', async () => {
    const ours = await after({ by: two })
    const mine = await holdingAs(one, [first, ours])
    const last = await holdingAs(one, [first, ours, await keyringAfter(mine.held, { by: two })])
    const storage = holding(first, await after({ by: code }))
    await refused('chain', 'one is missing here', () => followKeyring(storage, { ...last, kept: last.kept.filter(({ version }) => version !== 2) }))
    await refused('hash', 'the common one is not the one accepted', () => followKeyring(storage, { ...mine, kept: [{ ...mine.kept[0]!, hash: sha256(first.slice(1)) }, mine.kept[1]!] }))
    await expect(followKeyring(storage, { ...last, kept: mine.kept })).rejects.toThrow('another keyring is kept')
  })

  test('no key stays open but that of the keyring given', async () => {
    const [ours, out] = [await after({ by: two, newKey: true }), await after({ by: three, revoke: [one, two] })]
    const [gone, mutual] = [await after({ by: two, revoke: [three] }), await after({ by: three, revoke: [two] })]
    const won = await after({ by: code, newKey: true })
    const back = await keyringAfter((await common.openNext(won, one.reader))!, { by: code, newKey: true })
    for (const [mineLast, theirs, kind] of [
      [ours, [out], 'leftOut'],
      [ours, [won], undefined],
      [ours, [won, back], undefined],
      [gone, [mutual], 'wordsNeeded'],
      [gone, [won], 'returned'],
    ] as const) {
      const mine = await holdingAs(one, [first, mineLast])
      // Wiped, for a copy of its key that stays to be seen.
      mine.held.close()
      let followed: Followed
      const left = await secretsLeft(async () => void (followed = await followKeyring(holding(first, ...theirs), mine)))
      expect(followed!.issue?.kind).toBe(kind)
      expect(left.filter((key) => key !== 'a1'.repeat(32))).toEqual(kind ? [] : [followed!.keyring.vaultKey.read(hex)])
    }
  })
})

test('an entry that waited while the key changed is sealed again under the new one, and says the same', async () => {
  const author = tv().identifier
  const signer = signerOf(secret(group('keyring')[1]!.signerSeed))
  const [former, now] = [await heldAt(2), await heldAt(4)]
  const place = { vault: former.vault, identifier: identifier('ab'.repeat(16)), epoch: former.epoch }
  const waiting = await sealEntry(entryBody(author, 7, [{ record: 'r' }]), place, former.vaultKey, signer)
  let again = waiting
  const left = await secretsLeft(async () => {
    again = await sealEntryAgain(waiting, now, signer)
  })
  expect(left, 'the former key').not.toContain(former.vaultKey.read(hex))
  const read = openEntry(again, now.vault, now.vaultKey, (name) => now.signingKeyOf(name))
  const before = openEntry(waiting, former.vault, former.vaultKey, (name) => former.signingKeyOf(name))
  expect(read).toEqual({ ...before, epoch: 3, identifier: read.identifier })
  expect(read.identifier).not.toBe(before.identifier)
  await refused('decryption', 'the former key opens nothing of it', () => openEntry(again, now.vault, former.vaultKey, (name) => now.signingKeyOf(name)))
  await refused('epoch', 'a key that is not known yet', () => sealEntryAgain(again, former, signer))
  await refused('signature', 'the entry of another device', () => sealEntryAgain(waiting, now, signerOf(secret(group('keyring')[0]!.signerSeed))))
})
