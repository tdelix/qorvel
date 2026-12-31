import { openBackup } from '../../src/crypto/backup.ts'
import { sealBackup } from '../../src/crypto/backup-writer.ts'
import { base64url, concat, hex, readBase64url, type Bytes } from '../../src/crypto/bytes.ts'
import { gunzipUpTo, gzip } from '../../src/crypto/gzip.ts'
import { signerOf } from '../../src/crypto/ed25519.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import { recoveryIdentifier } from '../../src/crypto/identifier.ts'
import { Keyring } from '../../src/crypto/keyring.ts'
import { RecoveryKeys } from '../../src/crypto/recovery-keys.ts'
import { signedJson } from '../../src/crypto/signed-json.ts'
import { sodium } from '../../src/crypto/sodium.ts'
import { bytes, equal, group, keysGiven, refused, secret, secretsLeft, throws, type Checks, type Vectors } from './assert.ts'
import { firstKeyring, member, start, words as wordsOf, type Member } from './household.ts'
import { heldAt } from './keyring.ts'

type Case = Vectors['backup'][number] | Vectors['backupRefused'][number]
const headBytes = 148
const chunkBytes = 65_536
const mebibyte = 1_048_576
const first = () => group('backup')[0]!

/** The file whose parts these are, `padded` being the content of the case and its padding, or another one. */
function fileOf(case_: Case, padded: Uint8Array = paddedOf(case_)): Bytes {
  const { flip, cut, append } = { flip: undefined, cut: undefined, append: '', ...case_ }
  const [head, header] = [bytes(case_.head), bytes(case_.header)]
  const ad = concat(new TextEncoder().encode('qorvel/v1/blob'), head.subarray(7, 23), head.subarray(27, 43))
  const state = sodium.crypto_secretstream_xchacha20poly1305_init_pull(header, bytes(case_.fileKey))
  const count = padded.length / chunkBytes
  const chunks = Array.from({ length: count }, (_, index) =>
    sodium.crypto_secretstream_xchacha20poly1305_push(state, padded.slice(index * chunkBytes, (index + 1) * chunkBytes), ad, index === count - 1 ? 3 : 0),
  )
  const whole = concat(head, Uint8Array.of(1), header, ...chunks)
  if (flip !== undefined) whole[flip]! ^= 1
  return concat(whole.subarray(0, cut ?? whole.length), bytes(append))
}

function paddedOf({ content, paddedSize, mark }: Case, compressed = bytes(content)): Bytes {
  const padded = new Uint8Array(Math.max(paddedSize, Math.ceil((compressed.length + 1) / chunkBytes) * chunkBytes))
  padded.set(compressed)
  padded[compressed.length] = mark
  return padded
}

const open = async (case_: Case, file: Blob = new Blob([fileOf(case_)])) => openBackup(file, new RecoveryKeys(secret(case_.words)), case_.held > 0 ? await heldAt(case_.held) : null)
const aloneInAVault = async (): Promise<[Member, Keyring]> => [member('1'), await start(await firstKeyring([member('1')], wordsOf('1')), wordsOf('1'))]
const areWiped = (keys: Uint8Array[]) => keys.every((key) => key.every((byte) => byte === 0))

export const backupChecks: Checks = {
  async 'the words alone open the files of the vectors'() {
    const cases = group('backup')
    equal(cases.length, 5, 'cases')
    for (const case_ of cases) {
      const file = fileOf(case_)
      equal([file.length, hex(sha256(file))], [case_.size, case_.sha256], case_.name)
      const { author, covered, state, keyring } = await open(case_, new Blob([file]))
      equal(author, case_.author, case_.name)
      equal(Object.fromEntries(covered), case_.covered, case_.name)
      equal(state, case_.state, case_.name)
      equal([keyring.vault, keyring.epoch], [case_.head.slice(14, 46), case_.epoch], case_.name)
      const inFile = JSON.parse(new TextDecoder().decode((await gunzipUpTo(mebibyte, bytes(case_.content))).subarray(64))) as { keyring: string }
      equal(base64url(keyring.bytes), inFile.keyring, case_.name)
    }
  },

  async 'what is not a backup of the vault is refused by its own check, and leaves no key behind'() {
    const cases = group('backupRefused')
    const checks = 'author content decryption epoch length padding publicKey signature vault version'
    equal([cases.length, [...new Set(cases.map(({ error }) => error))].sort().join(' ')], [50, checks], 'cases and checks')
    for (const case_ of cases) {
      const file = new Blob([fileOf(case_)])
      const held = case_.held > 0 ? await heldAt(case_.held) : null
      const words = new RecoveryKeys(secret(case_.words))
      const left: string[] = []
      const given = await keysGiven(async () => left.push(...(await secretsLeft(() => refused(case_.error, case_.name, () => openBackup(file, words, held))))))
      equal(areWiped(given), true, `${case_.name}, keys left`)
      // What the reader was lent stays open: the words, that a pair is derived from.
      equal(left.length <= 1, true, `${case_.name}, secrets left`)
    }
  },

  async 'cut anywhere in its head, it is no backup'() {
    const file = fileOf(first())
    for (let size = 0; size < headBytes; size++) await refused('length', `${size} bytes`, () => open(first(), new Blob([file.subarray(0, size)])))
  },

  async 'the file of another vault is refused before the words serve'() {
    const case_ = group('backupRefused').find(({ error, held }) => error === 'vault' && held > 0)!
    const held = await heldAt(case_.held)
    equal((await keysGiven(() => refused('vault', case_.name, () => openBackup(new Blob([fileOf(case_)]), new RecoveryKeys(secret(case_.words)), held)))).length, 0, 'envelopes opened')
  },

  async 'a backup that opens leaves the vault key of its keyring alone, and closing it wipes that one'() {
    for (const case_ of [group('backup')[1]!, group('backup')[4]!]) {
      const held = case_.held > 0 ? await heldAt(case_.held) : null
      const words = new RecoveryKeys(secret(case_.words))
      const file = new Blob([fileOf(case_)])
      let keyring: Keyring | undefined
      const given = await keysGiven(async () => (keyring = (await openBackup(file, words, held)).keyring))
      equal(given.filter((key) => !areWiped([key])).map(hex), [keyring!.vaultKey.read(hex)], 'open')
      keyring!.close()
      equal(areWiped(given), true, 'closed')
      if (held) equal(held.vaultKey.read(hex) !== '00'.repeat(32), true, 'the keyring held stays open')
    }
  },

  /** Its length once compressed says nothing of what comes out. */
  async 'more than a device can read is refused before it all comes out'() {
    const zeros = (size: number) => gzip(new Uint8Array(size))
    const read = async (compressed: Bytes) => open(first(), new Blob([fileOf(first(), paddedOf(first(), compressed))]))
    const limit = 32 * mebibyte
    // As large as may be, it is read: it is no backup.
    const whole = await zeros(limit)
    await refused('content', '32 MiB', () => read(whole))
    await refused('tooLarge', 'one byte more', async () => read(await zeros(limit + 1)))
    // Whoever went to the end would see that it is damaged.
    const damaged = await zeros(1.5 * limit)
    damaged[damaged.length - 8]! ^= 1
    await refused('tooLarge', 'damaged far after the limit', () => read(damaged))
    await refused('content', 'damaged before it', () => read(whole.map((byte, index, { length }) => (index === length - 8 ? byte ^ 1 : byte))))
  },

  async 'more chunks than an attachment may have are refused, those it may have are not'() {
    const padded = new Uint8Array(801 * chunkBytes)
    // Whole chunks of zeros come after the mark.
    padded[790 * chunkBytes] = 0x80
    // The padding is right: only what is inside is not.
    await refused('content', '50 MiB', () => open(first(), new Blob([fileOf(first(), padded.subarray(0, 800 * chunkBytes))])))
    await refused('tooLarge', 'one chunk more', () => open(first(), new Blob([fileOf(first(), padded)])))
  },

  async 'a file is read no further than what refuses it'() {
    const file = fileOf(first())
    const after = new Uint8Array(4 * mebibyte)
    const lastByteRead = async (check: string, content: Bytes) => {
      let last = 0
      const spied = (blob: Blob, at: number): Blob =>
        Object.assign(blob, {
          slice: (from: number, to: number = blob.size) => spied(Blob.prototype.slice.call(blob, from, to), at + from),
          arrayBuffer: () => {
            last = Math.max(last, at + blob.size)
            return Blob.prototype.arrayBuffer.call(blob)
          },
        })
      await refused(check, check, () => open(first(), spied(new Blob([content, after]), 0)))
      return last
    }
    equal(await lastByteRead('version', file.map((byte, index) => (index === 0 ? byte ^ 1 : byte))), headBytes, 'another file')
    equal(await lastByteRead('decryption', file.map((byte, index) => (index === 200 ? byte ^ 1 : byte))), file.length, 'a chunk that was changed')
  },

  'a very long text is read as any other'() {
    const value = '\n"\\'.repeat(3_000_000)
    equal(signedJson(new TextEncoder().encode(JSON.stringify({ value })))['value'] === value, true, 'a string of escapes')
  },

  async 'a keyring of any length is read as its one text'() {
    const long = new Uint8Array(600_000).map((_, index) => index % 251)
    const text = base64url(long)
    equal(hex(sha256(readBase64url(text)!)), hex(sha256(long)), 'as long as a keyring may be')
    equal([readBase64url(''), readBase64url(`${text}=`), readBase64url('AB')], [new Uint8Array(0), null, null], 'nothing, a padding, bits that are lost')
  },

  async 'a backup written here is opened by the words of its keyring, and by no others, on a device or on none'() {
    const [own, held] = await aloneInAVault()
    const words = () => new RecoveryKeys(secret(wordsOf('1')))
    const signerOfOwn = signerOf(secret(own.signingSeed))
    const covered = new Map([[own.id, { max: 9, gaps: [[2, 3]] as [number, number][] }]])
    const state = [{ record: 'profile/p', field: 'name', value: 'É'.repeat(70_000), clock: '1-0-a' }]
    const file = new Blob([await sealBackup(held, own.id, signerOfOwn, covered, state)])
    for (const reader of [null, held]) {
      const { author, covered: seen, state: read, keyring } = await openBackup(file, words(), reader)
      equal([author, Object.fromEntries(seen), read], [own.id, Object.fromEntries(covered), state], 'what it says')
      equal(keyring.bytes, hex(held.bytes), 'its keyring')
      keyring.close()
    }
    await refused('decryption', 'other words', () => openBackup(file, new RecoveryKeys(secret('07'.repeat(32))), null))
    const other = new Blob([await sealBackup(held, own.id, signerOf(secret('08'.repeat(32))), covered, state)])
    await refused('signature', 'another signer', () => openBackup(other, words(), null))
    const [sealed, again] = [await file.arrayBuffer(), await sealBackup(held, own.id, signerOfOwn, covered, state)]
    equal(hex(new Uint8Array(sealed).slice(27, 200)) === hex(again.slice(27, 200)), false, 'nothing serves twice')
  },

  async 'more than a device can read is not written, nor in the name of the words'() {
    const [own, held] = await aloneInAVault()
    const signer = signerOf(secret(own.signingSeed))
    await refused('tooLarge', 'more than 32 MiB', () => sealBackup(held, own.id, signer, new Map(), [{ value: 'a'.repeat(32 * mebibyte) }]))
    await throws('RangeError', 'the words', () => sealBackup(held, recoveryIdentifier, signer, new Map(), []))
  },
}
