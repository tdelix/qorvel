import { expect, test } from 'vitest'
import { ascii, hex } from '../crypto/bytes.ts'
import { signerOf } from '../crypto/ed25519.ts'
import { entryBody, openEntry, sealEntry, sealEntryAgain } from '../crypto/journal-entry.ts'
import { bytes, group, identifier, refused, secret, secretsLeft } from '../../tests/crypto/assert.ts'
import { heldAt, tv } from '../../tests/crypto/keyring.ts'
import { followKeyring } from './keyring-follower.ts'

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

test('the keyring in force is known by its bytes, and nothing more is asked', async () => {
  const held = await heldAt(3)
  const storage = holding(...life.slice(0, 3))
  expect(await followKeyring(storage, held, tv())).toEqual({ keyring: held, isInForce: true })
  expect(storage.asked).toEqual([])
})

test('every version up to the one in force is read in turn', async () => {
  const held = await heldAt(1)
  const storage = holding(...life)
  let keyring = held
  const left = await secretsLeft(async () => {
    const followed = await followKeyring(storage, held, tv())
    expect(followed.isInForce).toBe(true)
    keyring = followed.keyring
  })
  expect([keyring.version, keyring.epoch]).toEqual([5, 3])
  expect(left, 'the key of a version on the way').not.toContain(group('keyring')[2]!.vaultKey)
  expect(storage.asked).toEqual([2, 3, 4, 5])
  // The one held stays open, for its caller.
  expect(held.vaultKey.read((key) => key.length)).toBe(32)
})

test('what does not follow stops it at the last one that does', async () => {
  const other = life[3]!.slice()
  other[100]! ^= 1
  for (const [name, storage, last] of [
    ['older than the one held', holding(life[0]!), 2],
    ['another one of the same version', holding(life[0]!, other), 2],
    ['a version is missing', holding(...life.slice(0, 3), null, life[4]!), 3],
    ['one was changed', holding(...life.slice(0, 3), other), 3],
    ['no keyring at all', holding(...life.slice(0, 3), ascii('nothing')), 3],
  ] as const) {
    const { keyring, isInForce } = await followKeyring(storage, await heldAt(2), tv())
    expect([keyring.version, isInForce], name).toEqual([last, false])
  }
})

test('a storage that stops answering on the way leaves no key behind', async () => {
  const held = await heldAt(1)
  const storage = holding(...life)
  const failing = { ...storage, keyringVersion: async (version: number) => (version === 4 ? Promise.reject(new Error('away')) : storage.keyringVersion(version)) }
  const left = await secretsLeft(() => followKeyring(failing, held, tv()).then(() => 'followed', (error: Error) => expect(error.message).toBe('away')))
  const own = [held.vaultKey.read(hex), group('keyring')[0]!.readers.find(({ id }) => id === tv().identifier)!.x25519Private]
  expect(left.filter((one) => !own.includes(one))).toEqual([])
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
