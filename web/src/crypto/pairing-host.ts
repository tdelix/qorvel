import { keyBytes } from './aead.ts'
import { concat, hex, randomBytes, type Bytes } from './bytes.ts'
import { sha256 } from './hash.ts'
import { identifierBytes, identifierOf, type Identifier } from './identifier.ts'
import type { KeyringDevice } from './keyring-body.ts'
import { isOrigin } from './origin.ts'
import { commitmentTo, confirmationCode, mailboxOf, overlap, publicBytes, readDescribed, requireKeys, transcriptOf, type PairingDevice, type PairingKeys } from './pairing.ts'
import { checkFormat, commitmentBytes, hostNonceBytes, PairingAttempt, pairingSecretBytes, revealBytes, type Random } from './pairing-attempt.ts'
import { writePairingLink } from './pairing-link.ts'
import { RefusedBytes } from './refused.ts'
import { Secret } from './secret.ts'
import type { ShortCode } from './short-code.ts'

/** The vault that takes a new device, and the one of its devices, `self`, that adds it. A synced folder has no origin. */
export type HostVault = { vault: Identifier; origin: string | null; devices: KeyringDevice[]; self: Identifier }

/**
 * One attempt to add a device, on the side of a device of the vault: `answer` to the commitment of the guest, then `agree` on its reveal.
 * Each message is read once from the storage and given once here. A refusal ends the attempt, as `close` does: nothing of it serves again,
 * and the caller deletes the mailbox.
 */
export class PairingHost {
  readonly #attempt: PairingAttempt
  readonly #vault: HostVault
  readonly #self: PairingKeys
  readonly #random: Random
  #answered: { commitment: Bytes; hostNonce: Bytes; response: Bytes } | null = null

  private constructor(attempt: PairingAttempt, vault: HostVault, self: PairingKeys, random: Random) {
    this.#attempt = attempt
    this.#vault = vault
    this.#self = self
    this.#random = random
  }

  /** Shows a QR code. */
  static showingCode(vault: HostVault & { origin: string }, random: Random = randomBytes): PairingHost {
    const self = hostKeys(vault)
    const mailbox = identifierOf(random(16))
    const privateKey = new Secret(random(keyBytes))
    return new PairingHost(new PairingAttempt({ case: 'qr', mailbox }, privateKey, new Secret(random(pairingSecretBytes))), vault, self, random)
  }

  /** Shows `code`, drawn for this attempt, which the user types on a device without a camera. */
  static showingShortCode(code: ShortCode, vault: HostVault, random: Random = randomBytes): PairingHost {
    const self = hostKeys(vault)
    const attempt = new PairingAttempt({ case: 'shortCode', mailbox: mailboxOf(code) }, new Secret(random(keyBytes)), new Secret(new Uint8Array()))
    return new PairingHost(attempt, vault, self, random)
  }

  get mailbox(): Identifier {
    return this.#attempt.place.mailbox
  }

  /** Text of the QR code, null without one. It holds a secret: shown on the screen, and nowhere else. None once the attempt is over. */
  get link(): string | null {
    if (this.#attempt.place.case !== 'qr') return null
    return this.#attempt.withShown((secret) => writePairingLink({ mailbox: this.mailbox, hostKey: this.#attempt.publicKey, secret, origin: this.#vault.origin! }))
  }

  /** The response to `message`, the commitment of the guest. The nonce of the host is drawn now that the guest can change nothing. */
  answer(message: Uint8Array): Bytes {
    return this.#attempt.step(0, () => {
      checkFormat(message, commitmentBytes)
      const commitment = new Uint8Array(message.subarray(1))
      const hostNonce = this.#random(hostNonceBytes)
      const content = concat(identifierBytes(this.#vault.vault), this.#attempt.publicKey, hostNonce, publicBytes(this.#self))
      const response = this.#attempt.sealResponse(content, commitment, this.#random)
      this.#answered = { commitment, hostNonce, response: response.slice() }
      return response
    })
  }

  /** What `message`, the reveal of the guest, leads to. Nothing in the vault has changed yet. */
  agree(message: Uint8Array): HostAgreement {
    const agreement = this.#attempt.step(1, () => {
      const { commitment, hostNonce, response } = this.#answered!
      const { place, publicKey: hostKey } = this.#attempt
      checkFormat(message, revealBytes)
      const guestKey = message.slice(1, 1 + keyBytes)
      const exchanged = this.#attempt.exchange(hostKey, guestKey)
      try {
        const described = exchanged.openReveal(message, commitment, response)
        if (hex(commitmentTo(place, guestKey, described)) !== hex(commitment)) throw new RefusedBytes('commitment')
        const guest = readDescribed(described)
        // Revoked ones too: none comes back under what it had.
        if (this.#vault.devices.some((device) => overlap(guest, device))) throw new RefusedBytes('known')
        const { vault, origin } = this.#vault
        const transcript = transcriptOf({ place, vault, origin: origin ?? '', hostKey, hostNonce, guestKey, host: this.#self, described })
        const token = exchanged.enrolmentToken(transcript)
        const tokenHash = token.read((bytes) => sha256(bytes))
        token.close()
        return new HostAgreement(confirmationCode(transcript), guest, this.#self.identifier, tokenHash)
      } finally {
        exchanged.close()
      }
    })
    this.close()
    return agreement
  }

  close(): void {
    this.#attempt.close()
  }
}

function hostKeys({ devices, self, origin }: HostVault): PairingKeys {
  if (origin !== null && !isOrigin(origin)) throw new RangeError('this is no origin')
  const [host, ...others] = devices.filter(({ identifier, seen }) => identifier === self && !seen)
  if (!host || others.length > 0) throw new RangeError('only an active device of the vault adds another')
  requireKeys(host)
  return host
}

/**
 * The device to add to the next keyring and, once that is done, the hash that lets it get a token from the storage, which learns it no
 * sooner.
 */
export type AcceptedGuest = { device: KeyringDevice; enrolmentTokenHash: Bytes }

/** What the host shows: a code, and the name that the guest gives itself. The user says whether the guest shows the same code. */
export class HostAgreement {
  readonly #code: string
  readonly #guest: PairingDevice
  readonly #self: Identifier
  readonly #tokenHash: Bytes

  constructor(code: string, guest: PairingDevice, self: Identifier, tokenHash: Bytes) {
    this.#code = code
    this.#guest = guest
    this.#self = self
    this.#tokenHash = tokenHash
  }

  get code(): string {
    return this.#code
  }

  get guestName(): string {
    return this.#guest.name
  }

  /** Only once the user said that both codes are the same. */
  accept(): AcceptedGuest {
    return { device: { ...this.#guest, addedBy: this.#self, seen: null, later: {} }, enrolmentTokenHash: this.#tokenHash }
  }
}
