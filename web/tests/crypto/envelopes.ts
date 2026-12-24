import { aeadOpen, aeadSeal } from '../../src/crypto/aead.ts'
import { hex, randomBytes } from '../../src/crypto/bytes.ts'
import { deviceSigner, ed25519PublicKey, ed25519Verify, signerOf } from '../../src/crypto/ed25519.ts'
import { envelopeBytes, openEnvelope, sealEnvelope, type EnvelopePurpose } from '../../src/crypto/envelope.ts'
import { recoveryIdentifier } from '../../src/crypto/identifier.ts'
import { Secret } from '../../src/crypto/secret.ts'
import { deviceRecipient, recipientOf, x25519PublicKey } from '../../src/crypto/x25519.ts'
import { asDeviceKey, bytes, equal, group, identifier, keysGiven, refused, secret, throws, type Checks } from './assert.ts'

type SealedFor = { vault: string; epoch: number; recipient: string; usage: number }
function purposeOf({ vault, epoch, recipient, usage }: SealedFor): EnvelopePurpose {
  if (usage === 1) return { use: 'vaultKeyToDevice', vault: identifier(vault), epoch, device: identifier(recipient) }
  equal(recipient, recoveryIdentifier, 'the recipient of a recovery envelope')
  return { use: usage === 2 ? 'vaultKeyToRecovery' : 'backupKeyToRecovery', vault: identifier(vault), epoch }
}

export const envelopeChecks: Checks = {
  async 'X25519 gives the published secrets, from bytes and from a key of the browser'() {
    for (const case_ of group('x25519')) {
      const privateKey = secret(case_.private)
      equal(await recipientOf(privateKey).agree(bytes(case_.public)), case_.shared, case_.name)
      const device = await deviceRecipient(await asDeviceKey('X25519', bytes(case_.private), x25519PublicKey(privateKey)))
      equal(device.publicKey, x25519PublicKey(privateKey).slice(), case_.name)
      equal(await device.agree(bytes(case_.public)), case_.shared, `${case_.name}, browser`)
    }
  },

  async 'a public key of low order is refused by the writer too, and by a key of the browser'() {
    const case_ = group('seal')[0]!
    const device = await deviceRecipient((await crypto.subtle.generateKey({ name: 'X25519' }, false, ['deriveBits'])) as CryptoKeyPair)
    for (const { name, public: publicKey } of group('x25519LowOrder')) {
      await refused('publicKey', name, () => sealEnvelope(secret(case_.key), bytes(publicKey), purposeOf(case_)))
      await refused('publicKey', `${name}, browser`, () => device.agree(bytes(publicKey)))
    }
  },

  'XChaCha20-Poly1305 gives the published bytes'() {
    for (const { name, key, nonce, ad, plain, sealed } of group('xchacha20Poly1305')) {
      equal(aeadSeal(secret(key), bytes(nonce), bytes(ad), bytes(plain)), sealed, name)
      equal(aeadOpen(secret(key), bytes(nonce), bytes(ad), bytes(sealed)), plain, name)
    }
  },

  async 'known random bytes give the envelopes of the vectors, and the recipient opens them'() {
    const cases = group('seal')
    equal([...new Set(cases.map(({ usage }) => usage))], [1, 2, 3], 'usages of the cases')
    for (const case_ of cases) {
      const sealed = await sealEnvelope(secret(case_.key), bytes(case_.recipientPublic), purposeOf(case_), secret(case_.ephemeralPrivate), bytes(case_.nonce))
      equal(sealed, case_.sealed, case_.name)
      const recipient = recipientOf(secret(case_.recipientPrivate))
      equal(recipient.publicKey, case_.recipientPublic, case_.name)
      equal(await openEnvelope(bytes(case_.sealed), recipient, purposeOf(case_)), case_.key, case_.name)
      const device = await deviceRecipient(await asDeviceKey('X25519', bytes(case_.recipientPrivate), bytes(case_.recipientPublic)))
      equal(await openEnvelope(bytes(case_.sealed), device, purposeOf(case_)), case_.key, `${case_.name}, browser`)
    }
  },

  async 'every change of an envelope is refused by its own check'() {
    for (const case_ of group('sealRefused')) {
      const privateKey = secret(case_.recipientPrivate)
      await refused(case_.error, case_.name, () => openEnvelope(bytes(case_.sealed), recipientOf(privateKey), purposeOf(case_)))
      const device = await deviceRecipient(await asDeviceKey('X25519', bytes(case_.recipientPrivate), x25519PublicKey(privateKey)))
      await refused(case_.error, `${case_.name}, browser`, () => openEnvelope(bytes(case_.sealed), device, purposeOf(case_)))
    }
  },

  async 'two envelopes of one key share nothing, and what they were made with is wiped'() {
    const case_ = group('seal')[0]!
    const seal = (ephemeral?: Secret) => sealEnvelope(secret(case_.key), bytes(case_.recipientPublic), purposeOf(case_), ephemeral)
    const [one, other] = [await seal(), await seal()]
    equal(one.length, envelopeBytes, 'size')
    for (const [from, to] of [[1, 33], [33, 57], [57, 105]] as const) {
      if (hex(one.slice(from, to)) === hex(other.slice(from, to))) throw new Error(`bytes ${from} to ${to} are the same`)
    }
    equal(await openEnvelope(one, recipientOf(secret(case_.recipientPrivate)), purposeOf(case_)), case_.key, 'opened')
    const ephemeral = new Secret(randomBytes(32))
    await seal(ephemeral)
    await throws('Error', 'the ephemeral key', () => ephemeral.read(hex))
  },

  async 'no copy of a key is left behind by an envelope once it is closed'() {
    const case_ = group('seal')[0]!
    const given = await keysGiven(async () => {
      const recipient = secret(case_.recipientPrivate)
      ;(await openEnvelope(await sealEnvelope(secret(case_.key), bytes(case_.recipientPublic), purposeOf(case_)), recipientOf(recipient), purposeOf(case_))).close()
    })
    equal(given.map(hex), Array(3).fill('00'.repeat(32)), 'two shared secrets and the opened key')
  },

  async 'a key or a nonce of another size, or an envelope for no device, is a mistake'() {
    const case_ = group('seal')[0]!
    const short = new Secret(new Uint8Array(31))
    const publicKey = bytes(case_.recipientPublic)
    await throws('RangeError', 'short key', () => sealEnvelope(short, publicKey, purposeOf(case_)))
    await throws('RangeError', 'short public key', () => sealEnvelope(secret(case_.key), publicKey.slice(1), purposeOf(case_)))
    await throws('RangeError', 'short private key', () => recipientOf(short))
    await throws('RangeError', 'short nonce', () => aeadOpen(secret(case_.key), new Uint8Array(23), publicKey, new Uint8Array(16)))
    await throws('RangeError', 'recovery as a device', () => sealEnvelope(secret(case_.key), publicKey, { use: 'vaultKeyToDevice', vault: identifier(case_.vault), epoch: 1, device: recoveryIdentifier }))
    await refused('length', 'shorter than a tag', () => aeadOpen(secret(case_.key), new Uint8Array(24), publicKey, new Uint8Array(15)))
  },

  async 'Ed25519 gives the published keys and signatures, from bytes and from a key of the browser'() {
    const cases = group('ed25519')
    equal(cases.map(({ message }) => message.length / 2), [0, 1, 2, 1023, 64], 'message sizes')
    for (const case_ of cases) {
      const seed = secret(case_.seed)
      equal(ed25519PublicKey(seed), case_.public, case_.name)
      equal(await signerOf(seed).sign(bytes(case_.message)), case_.signature, case_.name)
      const { privateKey } = await asDeviceKey('Ed25519', bytes(case_.seed), bytes(case_.public))
      equal(await deviceSigner(privateKey).sign(bytes(case_.message)), case_.signature, `${case_.name}, browser`)
      equal(seed, case_.seed, 'the seed stays as it was')
    }
  },

  'a signature gets the verdict every device gives'() {
    const cases = group('ed25519Verify')
    equal([cases.length, cases.filter(({ valid }) => valid).length], [17, 2], 'cases, and those valid')
    for (const { name, public: publicKey, message, signature, valid } of cases) equal(ed25519Verify(bytes(publicKey), bytes(message), bytes(signature)), valid, name)
    const { public: publicKey, signature } = group('ed25519')[0]!
    equal(ed25519Verify(bytes(publicKey).slice(1), new Uint8Array(0), bytes(signature)), false, 'short key')
    equal(ed25519Verify(bytes(publicKey), new Uint8Array(0), bytes(`${signature}00`)), false, 'long signature')
  },
}
