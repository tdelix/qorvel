import { hmac } from '@noble/hashes/hmac.js'
import { sha256 as nobleSha256 } from '@noble/hashes/sha2.js'
import { expand, extract } from '@noble/hashes/hkdf.js'
import { wordlist } from '@scure/bip39/wordlists/english.js'
import { ascii, hex } from '../../src/crypto/bytes.ts'
import { hkdfSha256, sha256 } from '../../src/crypto/hash.ts'
import { isOrigin } from '../../src/crypto/origin.ts'
import { readRecoveryWords, recoveryWords } from '../../src/crypto/recovery-code.ts'
import { RecoveryKeys } from '../../src/crypto/recovery-keys.ts'
import { Secret } from '../../src/crypto/secret.ts'
import { bytes, equal, group, secret, throws, type Checks, type Vectors } from './assert.ts'

const entropyOf = (typed: string, what: string): Secret => {
  const reading = readRecoveryWords(typed)
  if (reading.kind !== 'valid') throw new Error(`${what}: refused, ${reading.kind}`)
  return reading.entropy
}
const keysOf = (case_: Vectors['recoveryKeys'][number]) => new RecoveryKeys(secret(case_.entropy))

export const recoveryChecks: Checks = {
  'HMAC-SHA256 gives the published codes'() {
    for (const { name, key, data, mac } of group('hmacSha256')) {
      equal(hex(hmac(nobleSha256, bytes(key), bytes(data))).slice(0, mac.length), mac, name)
    }
  },

  'HKDF-SHA256 gives the published keys'() {
    for (const { name, ikm, salt, info, length, prk, okm } of group('hkdfSha256')) {
      equal(extract(nobleSha256, bytes(ikm), bytes(salt)), prk, `${name}, first step`)
      equal(expand(nobleSha256, bytes(prk), bytes(info), length), okm, `${name}, second step`)
      equal(hkdfSha256(secret(ikm), bytes(info), length, bytes(salt)), okm, name)
    }
    const ikm = secret('0b'.repeat(22))
    equal(hkdfSha256(ikm, ascii('use'), 32), hkdfSha256(ikm, ascii('use'), 32, new Uint8Array(32)).read(hex), 'no salt is 32 zero bytes')
  },

  'SHA-256 of pieces is that of the whole'() {
    equal(sha256(ascii('a'), ascii(''), ascii('bc')), 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad', 'abc')
  },

  'the list of words is the one of the standard'() {
    equal(sha256(ascii(wordlist.map((word) => `${word}\n`).join(''))), '2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda', 'the list')
  },

  async '32 bytes give their 24 words, and the words give them back'() {
    const cases = group('bip39')
    const whole = cases.filter(({ entropy }) => entropy.length === 64)
    equal([whole.length, cases.length], [8, 24], 'cases of 24 words, and all')
    for (const { name, entropy, words } of whole) {
      equal(recoveryWords(secret(entropy)).join(' '), words, name)
      equal(entropyOf(words, name), entropy, name)
    }
    for (const { name, entropy, words } of cases.filter((case_) => !whole.includes(case_))) {
      equal(readRecoveryWords(words), { kind: 'wordCount', count: words.split(' ').length }, name)
      await throws('RangeError', name, () => recoveryWords(secret(entropy)))
    }
  },

  'capitals and any white space are read'() {
    for (const { name, typed, entropy } of group('bip39Tolerated')) equal(entropyOf(typed, name), entropy, name)
    const { words, entropy } = group('bip39').at(-1)!
    for (const space of ['\t', '\n', '\r\n', '\u0085', ' ', ' ', '　', ' ']) equal(entropyOf(words.replaceAll(' ', space), 'space'), entropy, JSON.stringify(space))
    equal(readRecoveryWords(`﻿${words}`), { kind: 'unknownWord', position: 1 }, 'a byte order mark is no white space')
  },

  'each mistake in the words has its own refusal, which holds no word'() {
    for (const { name, typed, error, ...where } of group('bip39Refused')) equal(readRecoveryWords(typed), { kind: error, ...where }, name)
  },

  'the words give the two pairs, the vault and its locator'() {
    for (const case_ of group('recoveryKeys')) {
      const keys = keysOf(case_)
      const [sealing, signing] = [keys.sealingPair(), keys.signingPair()]
      equal(sealing.privateKey, case_.x25519Private, case_.name)
      equal(sealing.publicKey, case_.x25519Public, case_.name)
      equal(signing.privateKey, case_.ed25519Seed, case_.name)
      equal(signing.publicKey, case_.ed25519Public, case_.name)
      equal(keys.newVaultId(), case_.vaultId, case_.name)
      equal(keys.locator(), case_.locator, case_.name)
    }
  },

  'each storage has its own token'() {
    for (const case_ of group('recoveryKeys')) {
      const keys = keysOf(case_)
      for (const { origin, token, sha256: hash } of case_.tokens) {
        equal(isOrigin(origin), true, origin)
        const found = keys.storeToken(origin)
        equal(found, token, origin)
        equal(found.read(sha256), hash, origin)
      }
    }
  },

  async 'an origin of another form is refused'() {
    const keys = keysOf(group('recoveryKeys')[0]!)
    for (const origin of group('originsRefused')) {
      equal(isOrigin(origin), false, origin)
      await throws('RangeError', origin, () => keys.storeToken(origin))
    }
  },

  async 'a closed secret is wiped, gives nothing any more, and has no text'() {
    const array = bytes('0102')
    const one = new Secret(array)
    equal([String(one), JSON.stringify({ one })], ['Secret(hidden)', '{"one":"Secret(hidden)"}'], 'texts')
    one.close()
    equal(array, '0000', 'the array')
    await throws('Error', 'reading it', () => one.read(hex))

    const keys = keysOf(group('recoveryKeys')[0]!)
    keys.close()
    await throws('Error', 'keys closed', () => keys.locator())
    const entropy = secret('07'.repeat(32))
    new RecoveryKeys(entropy).close()
    equal(entropy, '07'.repeat(32), 'the entropy stays its owner’s')
    await throws('RangeError', '16 bytes', () => new RecoveryKeys(new Secret(new Uint8Array(16))))
  },
}
