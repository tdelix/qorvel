import { expect, test } from 'vitest'
import { hex } from '../crypto/bytes.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { secretsLeft } from '../../tests/crypto/assert.ts'
import { firstKeyring, keyringAfter, member, start, vault, words, type Change } from '../../tests/crypto/household.ts'
import { readFromHost } from './host-keyring.ts'
import { StorageUnreachable } from './storage.ts'

const [tv, phone, browser, other] = [member('1'), member('2'), member('3'), member('4')]
const code = words('1')
/** The keys of a vault that `act` left open; that of the device itself stays with its reader. */
const keysLeft = async (act: () => Promise<void>) => (await secretsLeft(act)).filter((key) => key !== 'a3'.repeat(32))
const joined = { vault, host: tv.device }

/** What `changes` make of the vault of the TV and of the phone, the first version first. */
async function versions(...changes: Change[]): Promise<Uint8Array[]> {
  const all: Uint8Array[] = [await firstKeyring([tv, phone], code)]
  let last: Keyring = await start(all[0]! as Uint8Array<ArrayBuffer>, code)
  for (const change of changes) {
    all.push(await keyringAfter(last, change))
    last = (await last.openNext(all.at(-1)!, tv.reader))!
  }
  return all
}

/** A storage that has them, the last one in force. */
const holding = (all: (Uint8Array | null)[]) => {
  const asked: number[] = []
  return {
    asked,
    keyring: async () => new Uint8Array(all.at(-1)!),
    keyringVersion: async (version: number) => {
      asked.push(version)
      const found = all[version - 1]
      return found ? new Uint8Array(found) : null
    },
  }
}
const read = (storage: Pick<ReturnType<typeof holding>, 'keyring' | 'keyringVersion'>, signal = new AbortController().signal) => readFromHost(storage, joined, browser.device, browser.reader, signal)

test('the keyring that the host signed is the only one to read when nothing came since', async () => {
  const storage = holding(await versions({ by: tv, add: [browser] }))
  const taken = await read(storage)
  expect(taken!.map(({ version }) => version)).toEqual([2])
  expect(storage.asked).toEqual([])
})

test('what the others changed since is passed over down to what the host signed, then read in turn', async () => {
  const all = await versions({ by: tv, add: [browser] }, { by: phone, add: [other] }, { by: phone, revoke: [other] })
  const storage = holding(all)
  let taken: Keyring[] | null = null
  const left = await keysLeft(async () => void (taken = await read(storage)))
  expect(taken!.map(({ version }) => version)).toEqual([2, 3, 4])
  const last = taken!.at(-1)! as Keyring
  expect(hex(last.bytes)).toBe(hex(all.at(-1)!))
  // That of the last one alone is given open.
  expect(left).toEqual([last.vaultKey.read(hex)])
  expect(storage.asked).toEqual([3, 2, 3])
})

test('nothing is taken from a storage that lacks one, gives another, or has none that the host signed for this device', async () => {
  const all = await versions({ by: tv, add: [browser] }, { by: phone, add: [other] }, { by: phone, revoke: [other] })
  const added = await versions({ by: phone, add: [browser] })
  const out = await versions({ by: tv, add: [browser] }, { by: phone, revoke: [browser] })
  const changed = new Uint8Array(all[2]!)
  changed[changed.length - 1]! ^= 1
  for (const [name, storage] of Object.entries({
    'one is missing on the way down': holding([all[0]!, all[1]!, null, all[3]!]),
    'that of the host is missing': holding([all[0]!, null, all[2]!, all[3]!]),
    'another version than the one asked for': holding([all[0]!, all[1]!, all[3]!, all[3]!]),
    'one was changed': holding([all[0]!, all[1]!, changed, all[3]!]),
    'another device let it in': holding(added),
    'it was taken out since': holding(out),
    'no keyring at all': holding([new Uint8Array(200)]),
  })) {
    let taken: Keyring[] | null = []
    const left = await keysLeft(async () => void (taken = await read(storage)))
    expect([taken, left], name).toEqual([null, []])
  }
})

test('a storage that does not answer is no refusal: it can be asked again', async () => {
  const all = await versions({ by: tv, add: [browser] }, { by: phone, add: [other] })
  const storage = { ...holding(all), keyringVersion: async () => Promise.reject(new StorageUnreachable()) }
  await expect(read(storage)).rejects.toThrow(StorageUnreachable)
})

/** A storage that gives, for any version, one more that another device signed: a member of the vault that helps it can make them without end. */
async function endless(onAsked: (count: number) => void) {
  const first = await firstKeyring([tv, phone], code)
  const held = await start(first, code)
  const at = (version: number) => keyringAfter(held, { by: phone, add: [browser], fault: { version } })
  let asked = 0
  return {
    keyring: () => at(4_000_000_000),
    keyringVersion: async (version: number) => {
      if (++asked > 200) throw new Error('without end')
      onAsked(asked)
      return at(version)
    },
  }
}

test('a storage that has versions without end above what the host signed is given up', async () => {
  let last = 0
  expect(await read(await endless((count) => (last = count)))).toBeNull()
  expect(last).toBeLessThanOrEqual(64)
})

test('nothing more is asked once it is given up', async () => {
  const [controller, reason] = [new AbortController(), new Error('given up')]
  let last = 0
  const storage = await endless((count) => {
    last = count
    if (count === 3) controller.abort(reason)
  })
  await expect(read(storage, controller.signal)).rejects.toBe(reason)
  expect(last).toBe(3)
})
