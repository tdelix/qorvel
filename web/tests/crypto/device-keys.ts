import { ascii } from '../../src/crypto/bytes.ts'
import { createDeviceKeys, publicKeyBytes } from '../../src/crypto/device-keys.ts'
import { deviceSigner, ed25519PublicKey, ed25519Verify, signerOf } from '../../src/crypto/ed25519.ts'
import { openEnvelope, sealEnvelope, type EnvelopePurpose } from '../../src/crypto/envelope.ts'
import { entryBody, openEntry, sealEntry } from '../../src/crypto/journal-entry.ts'
import { deviceRecipient } from '../../src/crypto/x25519.ts'
import { equal, group, identifier, refused, secret, throws, type Checks } from './assert.ts'

const purpose: EnvelopePurpose = { use: 'vaultKeyToDevice', vault: identifier('01'.repeat(16)), epoch: 1, device: identifier('02'.repeat(16)) }

export const deviceKeyChecks: Checks = {
  async 'the private keys of a device cannot be taken out of the browser'() {
    const { sealing, signing } = await createDeviceKeys()
    equal([sealing.privateKey.usages, signing.privateKey.usages], [['deriveBits'], ['sign']], 'usages')
    const wrapping = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['wrapKey'])
    for (const [name, { privateKey }] of Object.entries({ sealing, signing })) {
      equal(privateKey.extractable, false, name)
      for (const format of ['raw', 'pkcs8', 'jwk'] as const) {
        await throws('InvalidAccessError', `${name}, ${format}`, () => crypto.subtle.exportKey(format as 'pkcs8', privateKey))
      }
      await throws('InvalidAccessError', `${name}, wrapped`, () => crypto.subtle.wrapKey('pkcs8', privateKey, wrapping, { name: 'AES-GCM', iv: new Uint8Array(12) }))
    }
  },

  async 'a device opens the envelope made for it, and no other device does'() {
    const [mine, other] = [await createDeviceKeys(), await createDeviceKeys()]
    const key = '07'.repeat(32)
    const sealed = await sealEnvelope(secret(key), await publicKeyBytes(mine.sealing), purpose)
    equal(await openEnvelope(sealed, await deviceRecipient(mine.sealing), purpose), key, 'opened')
    const recipient = await deviceRecipient(other.sealing)
    await refused('decryption', 'another device', () => openEnvelope(sealed, recipient, purpose))
  },

  async 'the browser and libsodium accept the signatures of each other'() {
    const { signing } = await createDeviceKeys()
    const message = ascii('message')
    const signature = await deviceSigner(signing.privateKey).sign(message)
    equal(ed25519Verify(await publicKeyBytes(signing), message, signature), true, 'signed by the browser')
    equal(ed25519Verify(await publicKeyBytes(signing), ascii('messagf'), signature), false, 'another message')
    for (const { name, seed } of group('ed25519')) {
      const publicKey = await crypto.subtle.importKey('raw', ed25519PublicKey(secret(seed)).slice(), 'Ed25519', true, ['verify'])
      const byLibsodium = await signerOf(secret(seed)).sign(message)
      equal(await crypto.subtle.verify('Ed25519', publicKey, byLibsodium, message), true, `${name}, signed by libsodium`)
    }
  },

  async 'an entry signed by a device is read with its public key'() {
    const { signing } = await createDeviceKeys()
    const place = { vault: identifier('01'.repeat(16)), identifier: identifier('03'.repeat(16)), epoch: 1 }
    const author = identifier('02'.repeat(16))
    const vaultKey = secret('07'.repeat(32))
    const sealed = await sealEntry(entryBody(author, 1, []), place, vaultKey, deviceSigner(signing.privateKey))
    const publicKey = await publicKeyBytes(signing)
    equal(openEntry(sealed, place.vault, vaultKey, () => publicKey).author, author, 'author')
  },
}
