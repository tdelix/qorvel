import { openAttachment, sealAttachment, type AttachmentFacts, type AttachmentKind } from '../../src/crypto/attachment.ts'
import { concat, hex, randomBytes, type Bytes } from '../../src/crypto/bytes.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import type { Identifier } from '../../src/crypto/identifier.ts'
import { Secret } from '../../src/crypto/secret.ts'
import { sodium } from '../../src/crypto/sodium.ts'
import { unwrapFileKey, wrapFileKey } from '../../src/crypto/wrapped-key.ts'
import { bytes, equal, group, identifier, refused, secret, throws, type Checks } from './assert.ts'

const chunkBytes = 65_536
const sealedChunk = chunkBytes + 17
const place = { vault: identifier('01'.repeat(16)), identifier: identifier('02'.repeat(16)) }
const other = identifier('09'.repeat(16))
const key = () => secret('07'.repeat(32))
const pattern = (size: number): Bytes => Uint8Array.from({ length: size }, (_, index) => index % 251)
const same = (one: Uint8Array, two: Uint8Array, what: string) => equal(one.length === two.length && one.every((byte, index) => byte === two[index]), true, what)
const seal = async (content: Bytes, kind: AttachmentKind = 'sourceFile') => sealAttachment(content, kind, place, key())
const open = (sealed: Bytes, facts: AttachmentFacts, where = place, fileKey = key()) => openAttachment(sealed, where, fileKey, facts)
const placeOf = ({ vault, attachment }: { vault: string; attachment: string }): { vault: Identifier; identifier: Identifier } => ({ vault: identifier(vault), identifier: identifier(attachment) })
const changed = (array: Bytes, at: number): Bytes => array.map((byte, index) => (index === at ? byte ^ 1 : byte))

/** What only a holder of the file key can write: two chunks encrypted as they should be, under the tags the case wants. */
function forge(padded: Bytes, tags: number[]): Bytes {
  const header = new Uint8Array(24).fill(5)
  const ad = concat(new TextEncoder().encode('qorvel/v1/blob'), bytes(place.vault), bytes(place.identifier))
  const state = key().read((fileKey) => sodium.crypto_secretstream_xchacha20poly1305_init_pull(header, fileKey))
  const chunks = tags.map((tag, index) => sodium.crypto_secretstream_xchacha20poly1305_push(state, padded.slice(index * chunkBytes, (index + 1) * chunkBytes), ad, tag))
  return concat(Uint8Array.of(1), header, ...chunks)
}

export const attachmentChecks: Checks = {
  async 'a known header gives the attachments of the vectors, and they open'() {
    const cases = group('attachment')
    equal(cases.map(({ size }) => size), [0, 1, 65_536, 200_000], 'sizes')
    for (const case_ of cases) {
      const { sealed, facts } = await sealAttachment(pattern(case_.size), 'sourceFile', placeOf(case_), secret(case_.fileKey), bytes(case_.header))
      equal(sealed.length, case_.sealedSize, case_.name)
      equal(facts.sha256, case_.sha256, case_.name)
      equal([facts.size, facts.rawSize], [case_.size, null], case_.name)
      same(await open(sealed, facts, placeOf(case_), secret(case_.fileKey)), pattern(case_.size), case_.name)
    }
  },

  async 'content compressed elsewhere is read, and nothing may follow it'() {
    for (const case_ of group('attachmentGzip')) {
      const gzip = bytes(case_.gzip)
      const { sealed, facts } = await sealAttachment(gzip, 'sourceFile', placeOf(case_), secret(case_.fileKey), bytes(case_.header))
      equal(facts.sha256, case_.sha256, case_.name)
      same(await open(sealed, { ...facts, rawSize: case_.rawSize }, placeOf(case_), secret(case_.fileKey)), pattern(case_.rawSize), case_.name)

      const openWith = async (content: Bytes, rawSize: number) => {
        const made = await seal(content)
        return open(made.sealed, { ...made.facts, rawSize })
      }
      same(await openWith(gzip, case_.rawSize), pattern(case_.rawSize), 'as it is')
      const named = concat(gzip.slice(0, 3), Uint8Array.of(8), gzip.slice(4, 10), Uint8Array.of(97, 0), gzip.slice(10))
      const wrong: [string, Bytes, number][] = [
        ['one byte fewer announced', gzip, case_.rawSize - 1],
        ['one byte more announced', gzip, case_.rawSize + 1],
        ['a byte after', concat(gzip, Uint8Array.of(1)), case_.rawSize],
        ['zeros after', concat(gzip, new Uint8Array(100)), case_.rawSize],
        ['a second member', concat(gzip, gzip), 2 * case_.rawSize],
        ['a second member, not announced', concat(gzip, gzip), case_.rawSize],
        ['ended too early', gzip.slice(0, -1), case_.rawSize],
        ['another checksum', changed(gzip, gzip.length - 8), case_.rawSize],
        ['a name in the header', named, case_.rawSize],
        ['a flag of no field', gzip.map((byte, index) => (index === 3 ? 1 : byte)), case_.rawSize],
        ['nothing', new Uint8Array(0), 0],
        ['no gzip', pattern(100), 5],
      ]
      for (const [name, content, rawSize] of wrong) await refused('content', name, () => openWith(content, rawSize))
    }
  },

  async 'only what holds no secret is compressed'() {
    const content = new Uint8Array(300_000)
    for (const kind of ['channelIndex', 'snapshot', 'sourceFile'] as const) {
      const { sealed, facts } = await seal(content, kind)
      equal([facts.rawSize, sealed.length], kind === 'sourceFile' ? [null, 25 + 8 * sealedChunk] : [300_000, 25 + sealedChunk], kind)
      same(await open(sealed, facts), content, kind)
    }
  },

  async 'chunks cut, moved, changed or added are refused'() {
    const { sealed, facts } = await seal(pattern(200_000))
    const chunk = (index: number) => sealed.slice(25 + index * sealedChunk, 25 + (index + 1) * sealedChunk)
    const of = (...order: number[]) => concat(sealed.slice(0, 25), ...order.map(chunk))
    same(await open(of(0, 1, 2, 3), facts), pattern(200_000), 'in order')
    const wrong: [string, string, Bytes][] = [
      ['decryption', 'first two swapped', of(1, 0, 2, 3)],
      ['decryption', 'last two swapped', of(0, 1, 3, 2)],
      ['decryption', 'one twice', of(0, 0, 1, 2, 3)],
      ['decryption', 'a bit changed', changed(sealed, 100_000)],
      ['decryption', 'header changed', changed(sealed, 1)],
      ['length', 'empty', new Uint8Array(0)],
      ['length', 'cut in its header', sealed.slice(0, 24)],
      ['length', 'last chunk left out', of(0, 1, 2)],
      ['length', 'last chunk cut by one byte', sealed.slice(0, -1)],
      ['length', 'a byte after the end', concat(sealed, Uint8Array.of(0))],
      ['length', 'a chunk after the end', of(0, 1, 2, 3, 3)],
      ['version', 'another version', concat(Uint8Array.of(2), sealed.slice(1))],
    ]
    for (const [check, name, array] of wrong) await refused(check, name, () => open(array, facts))
  },

  async 'an attachment opens where it belongs alone'() {
    const { sealed, facts } = await seal(pattern(10))
    await refused('decryption', 'other vault', () => open(sealed, facts, { ...place, vault: other }))
    await refused('decryption', 'other attachment', () => open(sealed, facts, { ...place, identifier: other }))
    await refused('decryption', 'other key', () => open(sealed, facts, place, secret('09'.repeat(32))))
    await refused('hash', 'other hash', () => open(sealed, { ...facts, sha256: new Uint8Array(32) }))
    await refused('hash', 'no hash', () => open(sealed, { ...facts, sha256: new Uint8Array(0) }))
    await refused('hash', 'a byte after the hash', () => open(sealed, { ...facts, sha256: concat(facts.sha256, Uint8Array.of(0)) }))
  },

  async 'an end or a padding out of place is refused'() {
    const padded = new Uint8Array(2 * chunkBytes)
    padded[chunkBytes] = 0x80
    const facts = (sealed: Bytes, size = chunkBytes) => ({ sha256: sha256(sealed), size, rawSize: null })
    const good = forge(padded, [0, 3])
    equal((await open(good, facts(good))).length, chunkBytes, 'as it should be')
    for (const [name, tags] of [['no end', [0, 0]], ['an end too early', [3, 3]], ['a tag of no use', [1, 3]]] as const) {
      const sealed = forge(padded, [...tags])
      await refused('length', name, () => open(sealed, facts(sealed)))
    }
    for (const [name, at, value] of [['no mark', chunkBytes, 0], ['another mark', chunkBytes, 0x81], ['a byte in the zeros', 2 * chunkBytes - 1, 1]] as const) {
      const sealed = forge(padded.map((byte, index) => (index === at ? value : byte)), [0, 3])
      await refused('padding', name, () => open(sealed, facts(sealed)))
    }
    const larger = forge(new Uint8Array(2 * chunkBytes).map((_, index) => (index === 1 ? 0x80 : 0)), [0, 3])
    await refused('length', 'a tier larger than needed', () => open(larger, facts(larger, 1)))
  },

  async 'over 50 MiB once padded, it is refused'() {
    const limit = 50 * 1_048_576
    const { sealed, facts } = await seal(new Uint8Array(limit - 1))
    equal([sealed.length, facts.size], [52_442_425, limit - 1], 'the largest')
    equal((await open(sealed, facts)).length, limit - 1, 'the largest, opened')
    await refused('tooLarge', 'one byte more', () => seal(new Uint8Array(limit)))
    for (const size of [limit, -1, NaN]) await refused('tooLarge', `${size} announced`, () => open(new Uint8Array(100), { ...facts, size }))
  },

  async 'the file key is bound to its attachment and epoch'() {
    for (const case_ of group('fileKey')) {
      const [where, vaultKey] = [placeOf(case_), secret(case_.vaultKey)]
      const wrapped = wrapFileKey(secret(case_.fileKey), vaultKey, where, case_.epoch, bytes(case_.nonce))
      equal(wrapped, case_.wrapped, case_.name)
      equal(unwrapFileKey(wrapped, vaultKey, where, case_.epoch), case_.fileKey, case_.name)
      await refused('decryption', 'other epoch', () => unwrapFileKey(wrapped, vaultKey, where, case_.epoch + 1))
      await refused('decryption', 'other attachment', () => unwrapFileKey(wrapped, vaultKey, { ...where, identifier: other }, case_.epoch))
      await refused('decryption', 'other vault', () => unwrapFileKey(wrapped, vaultKey, { ...where, vault: other }, case_.epoch))
      await refused('length', 'cut', () => unwrapFileKey(wrapped.slice(1), vaultKey, where, case_.epoch))
      await throws('RangeError', 'short key', () => wrapFileKey(new Secret(randomBytes(31)), vaultKey, where, case_.epoch))
      equal(hex(wrapFileKey(secret(case_.fileKey), vaultKey, where, 1)) === hex(wrapFileKey(secret(case_.fileKey), vaultKey, where, 1)), false, 'two nonces')
    }
  },
}
