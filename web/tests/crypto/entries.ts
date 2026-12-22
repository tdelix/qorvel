import { concat, hex, randomBytes, type Bytes } from '../../src/crypto/bytes.ts'
import { signerOf } from '../../src/crypto/ed25519.ts'
import { identifierOf, recoveryIdentifier, type Identifier } from '../../src/crypto/identifier.ts'
import { entryBody, entryEpoch, openEntry, sealEntry } from '../../src/crypto/journal-entry.ts'
import { attachmentTiers, entryTiers, pad, tierAbove, unpad } from '../../src/crypto/padding.ts'
import { bytes, equal, group, identifier, refused, secret, throws, type Checks, type Vectors } from './assert.ts'

type Case = Vectors['journalEntry'][number]
const text = (body: string) => new TextDecoder().decode(bytes(body))
const encoded = (written: string): Bytes => new TextEncoder().encode(written)
const placeOf = (case_: Case) => ({ vault: identifier(case_.vault), identifier: identifier(case_.entry), epoch: case_.epoch })
const seal = (case_: Case, body: Bytes, place = placeOf(case_), nonce?: Bytes) => sealEntry(body, place, secret(case_.vaultKey), signerOf(secret(case_.authorSeed)), nonce)
const keyOf = ({ author, authorPublic }: { author: string; authorPublic: string }) => (asked: Identifier) => (asked === author ? bytes(authorPublic) : null)
const open = (case_: Case, entry: Bytes) => openEntry(entry, identifier(case_.vault), secret(case_.vaultKey), keyOf(case_))

export const entryChecks: Checks = {
  async 'data is padded to the tier above it, and comes back whole'() {
    for (const { tiers, size, padded } of group('padding')) {
      const what = `${tiers}, ${size} bytes`
      equal(tierAbove(tiers === 'entry' ? entryTiers : attachmentTiers, size) ?? null, padded ?? null, what)
      if (tiers !== 'entry') continue
      const data = new Uint8Array(size).fill(0x80)
      if (padded === null) await refused('tooLarge', what, () => pad(data, entryTiers))
      else {
        const found = pad(data, entryTiers)
        equal(hex(found) === hex(data) + '80' + '00'.repeat(padded - size - 1), true, what)
        equal(hex(unpad(found, entryTiers)) === hex(data), true, what)
      }
    }
    equal(unpad(pad(bytes('01800000'), entryTiers), entryTiers), '01800000', 'data that ends like a padding')
  },

  async 'a known nonce gives the entries of the vectors, and they give back what their author wrote'() {
    for (const case_ of group('journalEntry')) {
      const { records } = JSON.parse(text(case_.body))
      // The same fields in the same order. A number may be spelled otherwise, 2e-7 for 2e-07: the bytes that were signed are never rebuilt.
      equal(entryBody(identifier(case_.author), case_.counter, records), encoded(JSON.stringify(JSON.parse(text(case_.body)))), `${case_.name}, body`)
      equal(await seal(case_, bytes(case_.body), placeOf(case_), bytes(case_.nonce)), case_.sealed, case_.name)
      equal(entryEpoch(bytes(case_.sealed)), case_.epoch, case_.name)
      const { body, ...entry } = open(case_, bytes(case_.sealed))
      equal(body, case_.body, case_.name)
      equal(entry, { identifier: case_.entry, epoch: case_.epoch, author: case_.author, counter: case_.counter, records }, case_.name)
    }
  },

  async 'every change of an entry is refused by its own check'() {
    const cases = group('journalEntryRefused')
    equal([...new Set(cases.map(({ error }) => error))].sort(), ['author', 'content', 'decryption', 'length', 'padding', 'signature', 'version'], 'checks')
    for (const case_ of cases) {
      await refused(case_.error, case_.name, () => openEntry(bytes(case_.sealed), identifier(case_.vault), secret(case_.vaultKey), keyOf(case_)))
    }
  },

  async 'the counter is read as it was written, wherever its name appears'() {
    const case_ = group('journalEntry')[0]!
    const of = (counter: string, records = '[]') => encoded(`{"author":"${case_.author}",${counter},"records":${records}}`)
    for (const counter of ['1.0', '1e0', '1E0', '10e-1', '-1', '0', '9007199254740992', '9007199254740993', '"1"', 'true', '[1]']) {
      const entry = await seal(case_, of(`"counter":${counter}`))
      await refused('content', counter, () => open(case_, entry))
    }
    const accepted: [string, number][] = [
      ['"counter" \n:\t7 ', 7],
      ['"\\u0063ounter":7', 7],
      ['"counter":1.0,"counter":7', 7],
      ['"counter":"1","counter":7', 7],
      ['"counter":7,"x":"counter","y":[1.5,{"counter":1.0}],"z":"\\",\\"counter\\":1.0"', 7],
      ['"counter":9007199254740991', 9007199254740991],
    ]
    for (const [written, counter] of accepted) equal(open(case_, await seal(case_, of(written, '[{"counter":1.0}]'))).counter, counter, written)
    const last = await seal(case_, of('"counter":7,"counter":1.0'))
    await refused('content', 'the last one counts', () => open(case_, last))
  },

  async 'the same body is sealed again elsewhere'() {
    const case_ = group('journalEntry')[0]!
    const place = { vault: identifier(case_.vault), identifier: identifierOf(randomBytes(16)), epoch: 2 }
    const [one, other] = [await seal(case_, bytes(case_.body), place), await seal(case_, bytes(case_.body), place)]
    equal(hex(one) === hex(other), false, 'two nonces')
    const { body, identifier: name, epoch } = open(case_, one)
    equal([hex(body), name, epoch], [case_.body, place.identifier, 2], 'read')
  },

  async 'what no reader would take is not written'() {
    const case_ = group('journalEntry')[0]!
    const largest = new Uint8Array(524_288 - 64 - 1)
    equal((await seal(case_, largest)).length, 45 + 524_288 + 16, 'the largest')
    await refused('tooLarge', 'one byte more', () => seal(case_, new Uint8Array(largest.length + 1)))
    for (const counter of [0, -1, 1.5, NaN, 2 ** 53]) await throws('RangeError', `counter ${counter}`, () => entryBody(identifier(case_.author), counter, []))
    await throws('RangeError', 'recovery as an author', () => entryBody(recoveryIdentifier, 1, []))
    await refused('length', 'empty', () => entryEpoch(new Uint8Array(0)))
    await refused('version', 'other version', () => entryEpoch(Uint8Array.of(2)))
    await refused('length', 'over the largest tier', () => entryEpoch(concat(Uint8Array.of(1), new Uint8Array(44 + 1_048_576 + 16))))
  },
}
