import { aeadOpen, aeadSeal, keyBytes, nonceBytes, tagBytes } from './aead.ts'
import { concat, hex, type Bytes } from './bytes.ts'
import { hkdfSha256, sha256 } from './hash.ts'
import { identifierBytes } from './identifier.ts'
import { describedBytes, devicePublicBytes, label, placeBytes, type PairingPlace } from './pairing.ts'
import { RefusedBytes } from './refused.ts'
import { Secret } from './secret.ts'
import { x25519, x25519PublicKey } from './x25519.ts'

export type Random = (size: number) => Bytes

export const pairingVersion = 1
export const pairingSecretBytes = 16
export const hostNonceBytes = 32
export const commitmentBytes = [1 + keyBytes, 1 + keyBytes] as const
/** Vault, ephemeral key and nonce of the host, then its keys. */
const responseContentBytes = 16 + keyBytes + hostNonceBytes + devicePublicBytes
const revealNonceAt = 1 + keyBytes
const revealSealedAt = revealNonceAt + nonceBytes
export const revealBytes = [revealSealedAt + describedBytes[0] + tagBytes, revealSealedAt + describedBytes[1] + tagBytes] as const

/** The version first, then the length: what is inside is looked at only after both. */
export function checkFormat(message: Uint8Array, [shortest, longest]: readonly [number, number]): void {
  if (message.length === 0) throw new RefusedBytes('length')
  if (message[0] !== pairingVersion) throw new RefusedBytes('version')
  if (message.length < shortest || message.length > longest) throw new RefusedBytes('length')
}

const withVersion = (...pieces: Uint8Array[]): Bytes => concat(new Uint8Array([pairingVersion]), ...pieces)

/** Lends a key to `act` and wipes it. */
function using<Result>(key: Secret, act: (key: Secret) => Result): Result {
  try {
    return act(key)
  } finally {
    key.close()
  }
}

/**
 * The secrets of one side for one attempt: its ephemeral key and what the QR code gives, empty without one. Its steps are taken in order,
 * once each; one that fails wipes everything, and none follows.
 */
export class PairingAttempt {
  readonly place: PairingPlace
  readonly publicKey: Bytes
  readonly #privateKey: Secret
  readonly #shown: Secret
  /** The step that comes next, null when it is over. */
  #next: number | null = 0

  constructor(place: PairingPlace, privateKey: Secret, shown: Secret) {
    this.place = place
    this.publicKey = x25519PublicKey(privateKey)
    this.#privateKey = privateKey
    this.#shown = shown
  }

  step<Result>(number: number, act: () => Result): Result {
    if (this.#next !== number) throw new Error('a pairing takes each step once, in order')
    this.#next = null
    let isDone = false
    try {
      const result = act()
      isDone = true
      return result
    } finally {
      if (isDone) this.#next = number + 1
      else this.wipe()
    }
  }

  /** Gives the secret of the QR code to `act`, which does not close it. Fails once the attempt is over. */
  withShown<Result>(act: (shown: Secret) => Result): Result {
    return this.#shown.read(() => act(this.#shown))
  }

  /** Without a QR code, nothing secret is shared yet and `content` goes in clear: it holds nothing secret either. */
  sealResponse(content: Uint8Array, commitment: Uint8Array, random: Random): Bytes {
    if (this.place.case === 'shortCode') return withVersion(content)
    const nonce = random(nonceBytes)
    return withVersion(
      nonce,
      using(this.#responseKey(), (key) => aeadSeal(key, nonce, this.#responseData(commitment), content)),
    )
  }

  /**
   * What the host said. With a QR code, refused unless it saw `commitment` and knows the secret of the code. Without one, anyone could have
   * written it: the reveal then tells the host what was read, and the confirmation code tells the user the rest.
   */
  openResponse(message: Uint8Array, commitment: Uint8Array): Bytes {
    if (this.place.case === 'shortCode') {
      checkFormat(message, [1 + responseContentBytes, 1 + responseContentBytes])
      return new Uint8Array(message.subarray(1))
    }
    const size = 1 + nonceBytes + responseContentBytes + tagBytes
    checkFormat(message, [size, size])
    const sealedAt = 1 + nonceBytes
    return using(this.#responseKey(), (key) => aeadOpen(key, message.subarray(1, sealedAt), this.#responseData(commitment), message.subarray(sealedAt)))
  }

  /** What both sides have once each has the ephemeral key of the other. The caller closes it. */
  exchange(hostKey: Uint8Array, guestKey: Uint8Array): PairingExchange {
    const otherKey = hex(this.publicKey) === hex(hostKey) ? guestKey : hostKey
    const secret = using(x25519(this.#privateKey, otherKey), (shared) => shared.read((one) => this.#shown.read((other) => new Secret(concat(one, other)))))
    return new PairingExchange(this.place, secret, sha256(hostKey, guestKey))
  }

  /** The secrets are no longer needed, but a step may still follow. */
  wipe(): void {
    this.#privateKey.close()
    this.#shown.close()
  }

  close(): void {
    this.#next = null
    this.wipe()
  }

  #responseKey(): Secret {
    return hkdfSha256(this.#shown, label('response'), keyBytes, identifierBytes(this.place.mailbox))
  }

  #responseData(commitment: Uint8Array): Bytes {
    return concat(label('response'), placeBytes(this.place), commitment)
  }
}

/** The secret that both ephemeral keys give, tied to what the QR code showed, wiped by `close`. */
export class PairingExchange {
  readonly #place: PairingPlace
  readonly #secret: Secret
  readonly #keysHash: Bytes

  constructor(place: PairingPlace, secret: Secret, keysHash: Bytes) {
    this.#place = place
    this.#secret = secret
    this.#keysHash = keysHash
  }

  /** `described` is the guest as it presents itself; `response` is what it answers, to the last byte. */
  sealReveal(guestKey: Uint8Array, described: Uint8Array, commitment: Uint8Array, response: Uint8Array, nonce: Uint8Array): Bytes {
    return withVersion(
      guestKey,
      nonce,
      using(this.#revealKey(), (key) => aeadSeal(key, nonce, this.#revealData(commitment, response), described)),
    )
  }

  openReveal(message: Uint8Array, commitment: Uint8Array, response: Uint8Array): Bytes {
    const nonce = message.subarray(revealNonceAt, revealSealedAt)
    return using(this.#revealKey(), (key) => aeadOpen(key, nonce, this.#revealData(commitment, response), message.subarray(revealSealedAt)))
  }

  /** What lets the guest get a token of its own from the storage. It travels nowhere: each side computes it. */
  enrolmentToken(transcript: Uint8Array): Secret {
    return hkdfSha256(this.#secret, label('enrol'), keyBytes, sha256(transcript))
  }

  close(): void {
    this.#secret.close()
  }

  #revealKey(): Secret {
    return hkdfSha256(this.#secret, label('reveal'), keyBytes, this.#keysHash)
  }

  #revealData(commitment: Uint8Array, response: Uint8Array): Bytes {
    return concat(label('reveal'), placeBytes(this.#place), commitment, sha256(response))
  }
}
