import type { Bytes } from './bytes.ts'

/** The two pairs of this device. The browser uses their private keys and gives them to nobody, this site included. */
export type DeviceKeys = {
  /** X25519: opens the envelopes for this device. */
  sealing: CryptoKeyPair
  /** Ed25519: signs what this device writes. */
  signing: CryptoKeyPair
}

export async function createDeviceKeys(): Promise<DeviceKeys> {
  const [sealing, signing] = await Promise.all([
    crypto.subtle.generateKey({ name: 'X25519' }, false, ['deriveBits']),
    crypto.subtle.generateKey({ name: 'Ed25519' }, false, ['sign', 'verify']),
  ])
  return { sealing: sealing as CryptoKeyPair, signing: signing as CryptoKeyPair }
}

/** The 32 bytes that the other devices know. */
export const publicKeyBytes = async ({ publicKey }: CryptoKeyPair): Promise<Bytes> => new Uint8Array(await crypto.subtle.exportKey('raw', publicKey))
