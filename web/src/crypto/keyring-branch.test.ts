import { beforeAll, expect, test } from 'vitest'
import { hex, type Bytes } from './bytes.ts'
import { sha256 } from './hash.ts'
import { recoveryIdentifier } from './identifier.ts'
import type { Keyring } from './keyring.ts'
import { endOfFork, readBranch, type ForkEnd, type KeyringBranch } from './keyring-branch.ts'
import { bytes, identifier, secretsLeft } from '../../tests/crypto/assert.ts'
import { firstKeyring, keyringAfter, member, start, words, type Change } from '../../tests/crypto/household.ts'

const [tv, phone, kitchen, stranger] = [member('1'), member('2'), member('3'), member('4')]
const [code, otherCode] = [words('1'), words('2')]
let common: Keyring

beforeAll(async () => void (common = await start(await firstKeyring([tv, phone, kitchen], code, true), code)))

/** The keyrings that `changes` give in turn after the common one, as those who have a place there read them. */
async function chain(...changes: Change[]): Promise<Bytes[]> {
  const written: Bytes[] = []
  let held = common
  for (const change of changes) {
    written.push(await keyringAfter(held, change))
    // Any that stays reads it, for the next change to be made on top.
    const reader = [phone, kitchen, tv].find(({ id }) => !change.revoke?.some((one) => one.id === id) && held.body.devices.some(({ identifier, seen }) => identifier === id && !seen))!
    if (written.length < changes.length) held = (await held.openNext(written.at(-1)!, reader.reader))!
  }
  return written
}
const read = (written: Bytes[], reader = tv) => readBranch(common, written, reader.reader)
const told = ({ author, isByWords, hasOtherWords, revoked, keyrings }: KeyringBranch) => [author, isByWords, hasOtherWords, [...revoked], keyrings?.map(({ version }) => version) ?? null]

test('a branch tells who began it, who signed, who lost its place, and gives its keyrings', async () => {
  const written = await chain({ by: phone, revoke: [kitchen] }, { by: tv, add: [stranger] })
  const branch = (await read(written))!
  expect(told(branch)).toEqual([phone.id, false, false, [kitchen.id], [2, 3]])
  expect(hex(branch.firstHash)).toBe(hex(sha256(written[0]!)))
  expect(told((await read(await chain({ by: phone }, { by: code })))!)).toEqual([phone.id, true, false, [], [2, 3]])
  expect(told((await read(await chain({ by: code, newWords: otherCode }, { by: tv })))!)).toEqual([recoveryIdentifier, true, true, [], [2, 3]])
})

test('whoever joined after the common keyring and left since had no place to lose', async () => {
  expect(told((await read(await chain({ by: phone, add: [stranger] }, { by: phone, revoke: [stranger] })))!)).toEqual([phone.id, false, false, [], [2, 3]])
})

test('a branch that leaves its reader out says no more than who signed and who is left', async () => {
  expect(told((await read(await chain({ by: phone, revoke: [tv] })))!)).toEqual([phone.id, false, false, [tv.id], null])
  expect(told((await read(await chain({ by: kitchen }, { by: phone, revoke: [tv] })))!)).toEqual([kitchen.id, false, false, [tv.id], null])
  expect(told((await read(await chain({ by: code, revoke: [tv] })))!)).toEqual([recoveryIdentifier, true, false, [tv.id], null])
  expect(told((await read(await chain({ by: code, revoke: [tv], newWords: otherCode })))!), 'other words').toEqual([recoveryIdentifier, true, true, [tv.id], null])
})

test('of what comes after the keyring that leaves its reader out, only what the words signed counts, and all of it follows', async () => {
  const written = (...changes: Change[]) => chain({ by: phone, revoke: [tv] }, ...changes)
  const alone = [phone.id, false, false, [tv.id], null]
  expect(told((await read(await written({ by: phone, revoke: [kitchen] })))!), 'by a device').toEqual(alone)
  expect(told((await read(await written({ by: code, revoke: [kitchen] })))!)).toEqual([phone.id, true, false, [tv.id, kitchen.id], null])
  expect(told((await read(await written({ by: phone }, { by: code, newWords: otherCode })))!), 'other words').toEqual([phone.id, true, true, [tv.id], null])
  // Whoever has the new words alone is not known here.
  expect(told((await read(await written({ by: phone }, { by: otherCode, revoke: [kitchen] })))!), 'by words that nobody knows').toEqual(alone)
  const [out, next] = await written({ by: phone })
  const held = (await common.openNext(out!, phone.reader))!
  const faults: Change['fault'][] = [{ version: 4 }, { vault: identifier('01'.repeat(16)) }, { previousHash: sha256(bytes('00')) }]
  for (const fault of faults) expect(await read([out!, await keyringAfter(held, { by: code, fault: fault! })]), JSON.stringify(fault)).toBeNull()
  for (const [name, after] of [['no keyring at all', [bytes('01')]], ['one is missing', [await keyringAfter((await held.openNext(next!, phone.reader))!, { by: code })]]] as const) expect(await read([out!, ...after]), name).toBeNull()
})

test('only the key of the last keyring of a branch stays open, none when it is refused or leaves its reader out', async () => {
  const good = await chain({ by: phone, newKey: true }, { by: phone, newKey: true })
  let branch: KeyringBranch | null = null
  const opened = await secretsLeft(async () => void (branch = await read(good)))
  const [middle, last] = branch!.keyrings!
  expect(() => middle!.vaultKey.read(hex)).toThrow()
  expect(opened).toContain(last!.vaultKey.read(hex))
  const own = await secretsLeft(() => read([]))
  const kept = [common.vaultKey.read(hex), 'a1'.repeat(32)]
  const torn = good[1]!.slice()
  torn[torn.length - 1]! ^= 1
  const leaving = await chain({ by: phone, newKey: true }, { by: phone, revoke: [tv] })
  for (const written of [[good[0]!, torn], leaving]) expect((await secretsLeft(async () => void (await read(written)))).filter((one) => !kept.includes(one))).toEqual(own)
  expect(common.vaultKey.read((key) => key.length), 'the common one stays open').toBe(32)
})

test('a branch is refused whole for any of its keyrings', async () => {
  const good = await chain({ by: phone, newKey: true }, { by: tv })
  const [out] = await chain({ by: phone, revoke: [tv] })
  const changed = (sealed: Bytes) => {
    const other = sealed.slice()
    other[other.length - 1]! ^= 1
    return other
  }
  const after = async (change: Change) => [await keyringAfter(common, change)]
  const revoke = [tv]
  const withoutKitchen = await keyringAfter(common, { by: phone, revoke: [kitchen] })
  const byRevoked = await keyringAfter((await common.openNext(withoutKitchen, tv.reader))!, { by: kitchen, revoke })
  const cases: Record<string, Bytes[]> = {
    'no keyring': [],
    'the common one again': [common.bytes],
    'no keyring at all': [bytes('01')],
    'one is missing': [good[1]!],
    'a signature that does not hold': [good[0]!, changed(good[1]!)],
    'signed by a stranger': await after({ by: stranger }),
    'signed by other words': await after({ by: otherCode }),
    'new words by a device': await after({ by: phone, newWords: otherCode }),
    'out, a signature that does not hold': [changed(out!)],
    'out, signed by a stranger': await after({ by: stranger, revoke }),
    'out, signed by other words': await after({ by: otherCode, revoke }),
    'out, new words by a device': await after({ by: phone, newWords: otherCode, revoke }),
    'out, of another vault': await after({ by: phone, revoke, fault: { vault: identifier('01'.repeat(16)) } }),
    'out, a version too far': await after({ by: phone, revoke, fault: { version: 3 } }),
    'out, after another one': await after({ by: phone, revoke, fault: { previousHash: sha256(bytes('00')) } }),
    'out, signed by a device taken out before': [withoutKitchen, byRevoked],
    'sealed to a reader it lists as revoked': await after({ by: phone, revoke, fault: { extraRecipient: tv } }),
  }
  for (const [name, written] of Object.entries(cases)) expect(await read(written), name).toBeNull()
})

test('the rules of the format hold in their order, on both sides alike', () => {
  const id = (at: number) => identifier(at.toString(16).padStart(2, '0').repeat(16))
  const branch = (author: number, { byWords = false, otherWords = false, revoked = [] as number[], hash = author } = {}): KeyringBranch => ({
    ...{ author: id(author), isByWords: byWords, hasOtherWords: otherWords },
    ...{ revoked: new Set(revoked.map(id)), firstHash: Uint8Array.of(hash), keyrings: null },
  })
  const cases: [string, ForkEnd, KeyringBranch, KeyringBranch][] = [
    ['other words stop everything', 'wordsNeeded', branch(1, { byWords: true, otherWords: true }), branch(2, { revoked: [1] })],
    ['the words win over a revocation', 'ours', branch(9, { byWords: true }), branch(2, { revoked: [9] })],
    ['whoever revokes the author of the other wins', 'ours', branch(9, { revoked: [2] }), branch(2)],
    ['each revokes the other', 'wordsNeeded', branch(1, { revoked: [2] }), branch(2, { revoked: [1] })],
    ['the smaller hash', 'ours', branch(1), branch(2)],
    ['compared as unsigned bytes', 'ours', branch(1, { hash: 1 }), branch(2, { hash: 0x80 })],
    ['both by the words', 'ours', branch(0, { byWords: true, hash: 1 }), branch(0, { byWords: true, hash: 2 })],
    ['a revocation between two of the words counts for nothing', 'ours', branch(1, { byWords: true, hash: 1 }), branch(2, { byWords: true, hash: 2, revoked: [1] })],
  ]
  const across = { ours: 'theirs', theirs: 'ours', wordsNeeded: 'wordsNeeded' } as const
  for (const [name, expected, ours, theirs] of cases) expect([endOfFork(ours, theirs), endOfFork(theirs, ours)], name).toEqual([expected, across[expected]])
})
