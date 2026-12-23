import { keyBytes, nonceBytes } from './aead.ts'
import { concat, hex, randomBytes, type Bytes } from './bytes.ts'
import { identifierOf, type Identifier } from './identifier.ts'
import { isOrigin } from './origin.ts'
import { commitmentTo, confirmationCode, describe, mailboxOf, overlap, readKeys, transcriptOf, type PairingDevice, type PairingKeys } from './pairing.ts'
import { hostNonceBytes, PairingAttempt, pairingVersion, type Random } from './pairing-attempt.ts'
import type { PairingLink } from './pairing-link.ts'
import { RefusedBytes } from './refused.ts'
import { Secret } from './secret.ts'
import type { ShortCode } from './short-code.ts'
import { isLowOrder } from './x25519.ts'

const hostKeyAt = 16
const hostNonceAt = hostKeyAt + keyBytes
const hostAt = hostNonceAt + hostNonceBytes

/**
 * One attempt to join a vault, on the side of the new device: it leaves its `commitment`, answers the response of the host by a `reveal`,
 * then shows the code of `agree`. The response is read once from the storage and given once here. A refusal ends the attempt, as `close`
 * does.
 */
export class PairingGuest {
  /** Null for a synced folder. */
  readonly origin: string | null
  readonly #attempt: PairingAttempt
  /** From the QR code, null without one. */
  readonly #shownKey: Bytes | null
  readonly #self: PairingDevice
  readonly #described: Bytes
  readonly #committed: Bytes
  readonly #random: Random
  #agreement: GuestAgreement | null = null

  private constructor(attempt: PairingAttempt, shownKey: Bytes | null, origin: string | null, self: PairingDevice, described: Bytes, random: Random) {
    this.origin = origin
    this.#attempt = attempt
    this.#shownKey = shownKey
    this.#self = self
    this.#described = described
    this.#committed = commitmentTo(attempt.place, attempt.publicKey, described)
    this.#random = random
  }

  /** From a QR code, whose secret it takes over; refused for a key that gives nothing secret. `self` was drawn before. */
  static scan({ mailbox, hostKey, secret, origin }: PairingLink, self: PairingDevice, random: Random = randomBytes): PairingGuest {
    try {
      if (isLowOrder(hostKey)) throw new RefusedBytes('publicKey')
      const described = describe(self)
      return new PairingGuest(new PairingAttempt({ case: 'qr', mailbox }, new Secret(random(keyBytes)), secret), hostKey, origin, self, described, random)
    } catch (error) {
      secret.close()
      throw error
    }
  }

  /** From the short code typed by the user, on the storage chosen and signed in to on this device; a synced folder has no `origin`. */
  static typing(code: ShortCode, origin: string | null, self: PairingDevice, random: Random = randomBytes): PairingGuest {
    if (origin !== null && !isOrigin(origin)) throw new RangeError('this is no origin')
    const described = describe(self)
    const attempt = new PairingAttempt({ case: 'shortCode', mailbox: mailboxOf(code) }, new Secret(random(keyBytes)), new Secret(new Uint8Array()))
    return new PairingGuest(attempt, null, origin, self, described, random)
  }

  get mailbox(): Identifier {
    return this.#attempt.place.mailbox
  }

  /** The first message. It binds this device to its keys and its name, and tells nothing of them. */
  get commitment(): Bytes {
    return concat(new Uint8Array([pairingVersion]), this.#committed)
  }

  /** The last message, once `response` is there. With a QR code, it has to come from someone who saw it. */
  reveal(response: Uint8Array): Bytes {
    const [attempt, described, committed, guestKey] = [this.#attempt, this.#described, this.#committed, this.#attempt.publicKey]
    const message = attempt.step(0, () => {
      const content = attempt.openResponse(response, committed)
      const vault = identifierOf(content.subarray(0, hostKeyAt))
      const [hostKey, hostNonce] = [content.subarray(hostKeyAt, hostNonceAt), content.subarray(hostNonceAt, hostAt)]
      const host = readKeys(content, hostAt)
      if (!host || overlap(this.#self, host) || (this.#shownKey && hex(hostKey) !== hex(this.#shownKey))) throw new RefusedBytes('content')
      const exchanged = attempt.exchange(hostKey, guestKey)
      try {
        const transcript = transcriptOf({ place: attempt.place, vault, origin: this.origin ?? '', hostKey, hostNonce, guestKey, host, described })
        const sealed = exchanged.sealReveal(guestKey, described, committed, response, this.#random(nonceBytes))
        this.#agreement = new GuestAgreement(confirmationCode(transcript), attempt.place.case !== 'qr', new JoinedVault(vault, host, exchanged.enrolmentToken(transcript)))
        return sealed
      } finally {
        exchanged.close()
      }
    })
    attempt.wipe()
    return message
  }

  /** Once the storage has taken the reveal, and not before: until then, the code could still help someone choose their keys. */
  agree(): GuestAgreement {
    const agreement = this.#attempt.step(1, () => this.#agreement!)
    this.#agreement = null
    this.close()
    return agreement
  }

  close(): void {
    this.#attempt.close()
    this.#agreement?.close()
  }
}

/** What the new device shows, for the user to compare on the host. */
export class GuestAgreement {
  readonly #code: string
  readonly #asksUser: boolean
  readonly #vault: JoinedVault

  constructor(code: string, asksUser: boolean, vault: JoinedVault) {
    this.#code = code
    this.#asksUser = asksUser
    this.#vault = vault
  }

  get code(): string {
    return this.#code
  }

  /**
   * Whether the user has to say on this device too that both codes are the same: without a QR code, anyone can take the place of the host
   * and offer a vault of their own.
   */
  get asksUser(): boolean {
    return this.#asksUser
  }

  /**
   * The vault to join: it is good only once its keyring, signed by the host, holds this device. Until the user said yes when `asksUser`,
   * there is none: no token is exchanged and nothing is sent.
   */
  join(userSaidYes = false): JoinedVault {
    // Nothing but true is a yes, not even the event of a button.
    if (this.#asksUser && userSaidYes !== true) throw new Error('the user has not said yes on this device')
    return this.#vault
  }

  close(): void {
    this.#vault.close()
  }
}

/** The vault, the host whose signature its keyring has to bear, and the token that the storage exchanges once for that of this device. */
export class JoinedVault {
  readonly vault: Identifier
  readonly host: PairingKeys
  readonly enrolmentToken: Secret

  constructor(vault: Identifier, host: PairingKeys, enrolmentToken: Secret) {
    this.vault = vault
    this.host = host
    this.enrolmentToken = enrolmentToken
  }

  close(): void {
    this.enrolmentToken.close()
  }
}
