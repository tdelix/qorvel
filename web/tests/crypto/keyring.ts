import { aeadSeal } from '../../src/crypto/aead.ts'
import { ascii, concat, hex, readU16, u32, type Bytes } from '../../src/crypto/bytes.ts'
import { ed25519PublicKey, signerOf } from '../../src/crypto/ed25519.ts'
import { recoveryIdentifier } from '../../src/crypto/identifier.ts'
import { Keyring, type KeyringReader } from '../../src/crypto/keyring.ts'
import { readBranch } from '../../src/crypto/keyring-branch.ts'
import { bodyInJson as inJson, readKeyringBody, revoked, type KeyringDevice } from '../../src/crypto/keyring-body.ts'
import { nextKeyring } from '../../src/crypto/keyring-writer.ts'
import { entryTiers, pad } from '../../src/crypto/padding.ts'
import { RecoveryKeys } from '../../src/crypto/recovery-keys.ts'
import { deviceRecipient, recipientOf, x25519PublicKey } from '../../src/crypto/x25519.ts'
import { asDeviceKey, bytes, equal, group, identifier, keysGiven, refused, secret, throws, type Checks, type Vectors } from './assert.ts'

type Case = Vectors['keyring'][number]
const life = () => group('keyring')
const vault = () => identifier(life()[0]!.vault)
const wordsOf = ({ words }: Case) => new RecoveryKeys(secret(words))
const first = () => Keyring.openWithWords(bytes(life()[0]!.sealed), vault(), wordsOf(life()[0]!))
const readerOf = ({ id, x25519Private }: { id: string; x25519Private: string }): KeyringReader => ({ identifier: identifier(id), recipient: recipientOf(secret(x25519Private)) })
/** The device that is there from the first version to the last. */
export const tv = () => readerOf(life()[0]!.readers.find(({ id }) => id !== recoveryIdentifier)!)

/** What the TV holds after `version`, every one before having been read in turn. */
export async function heldAt(version: number): Promise<Keyring> {
  let held = await first()
  for (const case_ of life().slice(1, version)) held = (await held.openNext(bytes(case_.sealed), tv()))!
  return held
}

/** All that it accepted up to `version`. */
export const keptUpTo = (version: number): Promise<Keyring[]> => Promise.all(Array.from({ length: version }, (_, index) => heldAt(index + 1)))

/** The keyring of a case under its signature once more, after a change of what it says. */
async function signedAgain({ sealed, inside, vaultKey, signerSeed }: Case, { version, signer }: { version?: number; signer?: string } = {}): Promise<Bytes> {
  const before = bytes(sealed)
  const insideAt = 59 + readU16(before, 57) * 121 + 28
  const visible = before.slice(0, insideAt - 28)
  // The first one follows none.
  if (version !== undefined) visible.set(concat(u32(version), visible.slice(21, 25), new Uint8Array(32)), 17)
  const body = JSON.parse(new TextDecoder().decode(bytes(inside)))
  const padded = pad(new TextEncoder().encode(JSON.stringify({ ...body, ...(signer && { signer }) })), entryTiers)
  const nonce = new Uint8Array(24)
  const encrypted = aeadSeal(secret(vaultKey), nonce, concat(ascii('qorvel/v1/inside-keyring'), visible.subarray(0, 57)), padded)
  const signed = concat(visible, nonce, u32(encrypted.length), encrypted)
  return concat(signed, await signerOf(secret(signerSeed)).sign(concat(ascii('qorvel/v1/keyring'), signed)))
}

const signing = (name: string, seed: string) => ({ identifier: identifier(name), publicKey: ed25519PublicKey(secret(seed)), sign: signerOf(secret(seed)).sign })

export const keyringChecks: Checks = {
  async 'every version of a keyring is read by all it is sealed to, a key of the browser included'() {
    const cases = life()
    equal(cases.map(({ version, epoch, readers }) => [version, epoch, readers.length]), [[1, 1, 2], [2, 1, 3], [3, 2, 2], [4, 3, 2], [5, 3, 3]], 'versions, epochs and readers')
    for (const case_ of cases) {
      const held = await heldAt(case_.version - 1)
      for (const reader of case_.readers) {
        const privateKey = bytes(reader.x25519Private)
        const device = await deviceRecipient(await asDeviceKey('X25519', privateKey, x25519PublicKey(secret(reader.x25519Private)).slice()))
        for (const opener of [readerOf(reader), { identifier: identifier(reader.id), recipient: device }]) {
          const keyring = case_.version === 1 ? await first() : (await held.openNext(bytes(case_.sealed), opener))!
          equal([keyring.vault, keyring.version, keyring.epoch], [case_.vault, case_.version, case_.epoch], case_.name)
          equal(keyring.vaultKey, case_.vaultKey, case_.name)
          equal(keyring.hash, case_.sha256, case_.name)
          equal(keyring.body.signer, case_.signer, case_.name)
          equal(inJson(keyring), JSON.parse(new TextDecoder().decode(bytes(case_.inside))), case_.name)
        }
      }
    }
  },

  async 'everything that does not follow is refused by its own check, and leaves no key behind'() {
    const cases = group('keyringRefused')
    const checks = 'author chain content decryption epoch fork gap length padding recipients returned rollback signature vault version'
    equal([cases.length, [...new Set(cases.map(({ error }) => error))].sort().join(' ')], [108, checks], 'cases and checks')
    // Those told from what the storage sees as well.
    const visible = ['version', 'length', 'vault', 'rollback', 'fork', 'gap', 'chain']
    const held = new Map<number, Keyring>()
    for (const version of new Set(cases.map((case_) => case_.held))) if (version > 0) held.set(version, await heldAt(version))
    for (const case_ of cases) {
      const reader = readerOf({ id: case_.reader, x25519Private: case_.x25519Private })
      const words = wordsOf(life()[0]!)
      const left = await keysGiven(() =>
        refused(case_.error, case_.name, () => (case_.held === 0 ? Keyring.openWithWords(bytes(case_.sealed), vault(), words) : held.get(case_.held)!.openNext(bytes(case_.sealed), reader))),
      )
      equal(left.map(hex).filter((key) => /[^0]/.test(key)), [], `${case_.name}, keys left`)
      if (visible.includes(case_.error)) equal(left.length, 0, `${case_.name}, envelopes opened`)
    }
  },

  async 'the same draws give the bytes of the vectors'() {
    // The first one is for whoever creates a vault.
    const cases = life().filter(({ version }) => version > 1)
    equal(cases.map(({ version }) => version), [2, 3, 4, 5], 'versions')
    for (const case_ of cases) {
      const draws = case_.random.map(bytes)
      const random = (size: number) => {
        equal(draws[0]?.length, size, `${case_.name}, a draw`)
        return draws.shift()!
      }
      const { devices } = readKeyringBody(bytes(case_.inside), case_.epoch)
      equal(await nextKeyring(await heldAt(case_.version - 1), signing(case_.signer, case_.signerSeed), devices, { random, ...(case_.changesCode && { newWords: wordsOf(case_) }) }), case_.sealed, case_.name)
      equal(draws.length, 0, `${case_.name}, draws left`)
    }
  },

  async 'whoever may not sign writes nothing'() {
    const [held, seed] = [await heldAt(3), life()[2]!.signerSeed]
    const lost = held.body.devices.find(({ seen }) => seen)!
    for (const [what, name] of [['the key of another', recoveryIdentifier], ['a revoked device', lost.identifier], ['an unknown one', vault()]] as const) {
      await refused('author', what, () => nextKeyring(held, signing(name, seed), held.body.devices))
    }
  },

  async 'only the words of the vault give it others, and not themselves again'() {
    const held = await heldAt(3)
    const [former, others] = [wordsOf(life()[0]!), wordsOf(life()[3]!)]
    const device = held.body.devices.find(({ seen }) => !seen)!.identifier
    const sign = { identifier: device, publicKey: held.signingKeyOf(device)!, sign: signerOf(secret(life()[0]!.signerSeed)).sign }
    await refused('author', 'a device', () => nextKeyring(held, sign, held.body.devices, { newWords: others }))
    await throws('RangeError', 'the same words', () => nextKeyring(held, signing(recoveryIdentifier, life()[0]!.signerSeed), held.body.devices, { newWords: former }))
  },

  async 'the words draw another key when the one there is doubtful, and drop what is not known before they lack room'() {
    const held = await heldAt(3)
    const words = signing(recoveryIdentifier, life()[0]!.signerSeed)
    const read = async (devices: KeyringDevice[]) => (await held.openNext(await nextKeyring(held, words, devices, { isKeyDoubtful: true }), tv()))!
    const next = await read(held.body.devices)
    equal([next.version, next.epoch, next.body.signer], [4, 3, recoveryIdentifier], 'the next one')
    equal(next.vaultKeyOf(held.epoch), held.vaultKey.read(hex), 'the key of before')
    const noted = (note: string) => held.body.devices.map((device) => ({ ...device, later: { note } }))
    equal((await read(noted('kept'))).body.devices.map(({ later }) => later), noted('kept').map(({ later }) => later), 'with room')
    // More than any reader keeps, for the room to lack with two devices.
    equal((await read(noted('n'.repeat(300_000)))).body.devices.map(({ later }) => later), noted('').map(() => ({})), 'without room')
  },

  'a revoked device keeps the first gaps alone, and nothing after them'() {
    const gaps = Array.from({ length: 40 }, (_, index): [number, number] => [2 * index + 2, 2 * index + 2])
    const [device] = readKeyringBody(bytes(life()[0]!.inside), 1).devices
    equal(revoked(device!, { max: 100, gaps }).seen, { max: 65, gaps: gaps.slice(0, 32) }, 'cut')
    equal(revoked(device!, { max: 100, gaps: gaps.slice(0, 32) }).seen, { max: 100, gaps: gaps.slice(0, 32) }, 'whole')
  },

  async 'only a reader without an envelope is left out: one that has its own, in a keyring sealed to others than those it lists, holds none'() {
    const cases = group('keyringRefused').filter(({ error }) => error === 'recipients')
    equal([...new Set(cases.map(({ leftOut }) => leftOut))].sort(), [false, true], 'both are there')
    for (const { name, held, reader, x25519Private, sealed, leftOut } of cases) {
      const branch = await readBranch(await heldAt(held), [bytes(sealed)], readerOf({ id: reader, x25519Private }))
      equal([branch !== null, branch?.keyrings ?? null], [leftOut, null], name)
    }
  },

  async 'a private part is refused for what it says, whatever would be noticed later'() {
    const { inside, epoch } = life()[4]!
    const change = async (what: string, act: (body: ReturnType<typeof inJson>) => void) => {
      const body = JSON.parse(new TextDecoder().decode(bytes(inside)))
      act(body)
      await refused('content', what, () => readKeyringBody(new TextEncoder().encode(JSON.stringify(body)), epoch))
    }
    await change('two devices of one identifier', ({ devices }) => (devices[1]!.id = devices[0]!.id))
    await change('the identifier of the words', ({ devices }) => (devices[0]!.id = recoveryIdentifier))
    await change('the words by their identifier', (body) => (body.signer = recoveryIdentifier))
    await change('an old key of another epoch', ({ oldKeys }) => (oldKeys[0]!.epoch = 1))
    await change('an old key missing', ({ oldKeys }) => oldKeys.pop())
    await change('an old key too many', ({ oldKeys }) => oldKeys.push({ ...oldKeys[1]!, epoch: 0 }))
  },

  async 'what another version said is there for whoever writes the next one'() {
    for (const { name, epoch, inside, written } of [...group('keyringLater'), ...group('keyringLimits')]) {
      const read = () => readKeyringBody(bytes(inside), epoch)
      if (written === null) await refused('content', name, read)
      else equal(inJson({ epoch, body: read() }), JSON.parse(new TextDecoder().decode(bytes(written))), name)
    }
  },

  async 'a keyring at its limits is read'() {
    for (const { name, held, reader, x25519Private, sealed, devices, epoch } of group('keyringAccepted')) {
      const keyring = (await (await heldAt(held)).openNext(bytes(sealed), readerOf({ id: reader, x25519Private })))!
      equal([keyring.body.devices.length, keyring.epoch], [devices, epoch], name)
    }
  },

  async 'a device that another one let in starts from what that one signed, and from nothing else'() {
    const cases = group('keyringFromHost')
    const checks = 'author content decryption recipients signature vault'
    equal([cases.length, [...new Set(cases.flatMap(({ error }) => error ?? []))].sort().join(' ')], [21, checks], 'cases and checks')
    const shown = ({ id, x25519, ed25519 }: (typeof cases)[number]['host']) => ({ identifier: identifier(id), sealingKey: bytes(x25519), signingKey: bytes(ed25519) })
    for (const { name, vault, host, guest, x25519Private, sealed, error } of cases) {
      const reader = readerOf({ id: guest.id, x25519Private })
      const openIt = () => Keyring.openFromHost(bytes(sealed), identifier(vault), shown(host), shown(guest), reader)
      if (error === null) {
        const keyring = await openIt()
        equal([keyring.vault, keyring.body.signer, hex(keyring.signingKeyOf(reader.identifier)!)], [vault, host.id, guest.ed25519], name)
        keyring.close()
        continue
      }
      const left = await keysGiven(() => refused(error, name, openIt))
      equal(left.map(hex).filter((key) => /[^0]/.test(key)), [], `${name}, keys left`)
    }
  },

  async 'the keyring held is no news'() {
    equal(await (await heldAt(3)).openNext(bytes(life()[2]!.sealed), tv()), null, 'the same again')
  },

  async 'a revoked device reads nothing more, and signs nothing more'() {
    const [created, added, revoked] = life()
    const lost = readerOf(added!.readers.find(({ id }) => created!.readers.every((reader) => reader.id !== id))!)
    const held = (await (await first()).openNext(bytes(added!.sealed), lost))!
    await refused('recipients', 'revoked', () => held.openNext(bytes(revoked!.sealed), lost))
    const last = await heldAt(5)
    equal([held.signingKeyOf(lost.identifier) === null, last.signingKeyOf(lost.identifier), last.signingKeyOf(vault())], [false, null, null], 'keys that prove an author')
    for (const { identifier: name, signingKey, seen } of last.body.devices) equal(last.signingKeyOf(name), seen ? null : (signingKey as Bytes), name)
  },

  async 'the words in force are enough to start'() {
    const [, , , changed, last] = life()
    const start = await Keyring.openWithWords(bytes(changed!.sealed), vault(), wordsOf(changed!))
    equal([start.version, (await start.openNext(bytes(last!.sealed), tv()))!.version], [4, 5], 'from the change of code')
    equal((await Keyring.openWithWords(bytes(last!.sealed), vault(), wordsOf(last!))).version, 5, 'from a later one')
    await refused('vault', 'another vault', () => Keyring.openWithWords(bytes(last!.sealed), identifier('01'.repeat(16)), wordsOf(last!)))
  },

  async 'the keyring of a backup may come from a device of its own list, and from no other'() {
    const [, added, revoked] = life()
    const openIt = (sealed: Bytes) => Keyring.openFromBackup(sealed, vault(), wordsOf(added!))
    equal((await openIt(bytes(added!.sealed))).version, 2, 'as it was signed')
    equal((await openIt(await signedAgain(added!))).version, 2, 'signed again as it was')
    await refused('author', 'a first version', async () => openIt(await signedAgain(added!, { version: 1 })))
    await refused('signature', 'a second signature', async () => openIt(concat(bytes(added!.sealed), bytes(added!.sealed).slice(-64))))
    const lost = JSON.parse(new TextDecoder().decode(bytes(revoked!.inside))).devices.find(({ state }: { state: string }) => state === 'revoked').id
    await refused('author', 'a revoked one', async () => openIt(await signedAgain(revoked!, { signer: lost })))
  },

  async 'starting from the words leaves none of their keys behind, whether it works or not'() {
    const [created, , , changed] = life()
    for (const [words, opens] of [[wordsOf(changed!), true], [wordsOf(created!), false]] as const) {
      const pairs = [words.sealingPair(), words.signingPair()] as const
      Object.assign(words, { sealingPair: () => pairs[0], signingPair: () => pairs[1] })
      const left = await keysGiven(async () => {
        if (opens) (await Keyring.openWithWords(bytes(changed!.sealed), vault(), words)).close()
        else await refused('decryption', 'the words of before', () => Keyring.openWithWords(bytes(changed!.sealed), vault(), words))
      })
      equal(left.map(hex).filter((key) => /[^0]/.test(key)), [], 'vault keys')
      for (const { privateKey } of pairs) await throws('Error', 'a private key of the words', () => privateKey.read(hex))
    }
  },

  async 'every earlier vault key is found'() {
    const held = await heldAt(5)
    for (const { epoch, vaultKey } of life()) equal(held.vaultKeyOf(epoch), vaultKey, `epoch ${epoch}`)
    const left = await keysGiven(async () => held.vaultKeyOf(1)!.close())
    equal(left.map(hex), Array(2).fill('00'.repeat(32)), 'the keys found on the way')
    for (const epoch of [0, 4, 1.5, NaN]) equal(held.vaultKeyOf(epoch), null, `epoch ${epoch}`)
  },

  async 'the keyring a device kept is read again by its hash'() {
    const [, before, case_] = life()
    const [sealed, hash] = [bytes(case_!.sealed), bytes(case_!.sha256)]
    equal((await Keyring.reopen(sealed, hash, vault(), tv())).vaultKey, case_!.vaultKey, 'read again')
    await refused('hash', 'another one', () => Keyring.reopen(bytes(before!.sealed), hash, vault(), tv()))
    await refused('vault', 'another vault', () => Keyring.reopen(sealed, hash, identifier('01'.repeat(16)), tv()))
  },

  async 'closing a keyring wipes its key'() {
    const left = await keysGiven(async () => {
      const keyring = await heldAt(1)
      keyring.close()
      await throws('Error', 'the vault key', () => keyring.vaultKey.read(hex))
    })
    equal(left.map(hex).filter((key) => /[^0]/.test(key)), [], 'keys left')
  },
}
