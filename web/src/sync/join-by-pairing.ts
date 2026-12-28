import { randomBytes } from '../crypto/bytes.ts'
import { publicKeyBytes, type DeviceKeys } from '../crypto/device-keys.ts'
import { identifierOf, type Identifier } from '../crypto/identifier.ts'
import type { Keyring } from '../crypto/keyring.ts'
import type { PairingDevice } from '../crypto/pairing.ts'
import { PairingGuest, type GuestAgreement, type JoinedVault } from '../crypto/pairing-guest.ts'
import type { PairingLink } from '../crypto/pairing-link.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import type { Secret } from '../crypto/secret.ts'
import type { ShortCode } from '../crypto/short-code.ts'
import { deviceRecipient } from '../crypto/x25519.ts'
import { enrolDeviceKeys, keepKeyring, keptKeyrings, KeyringMoved } from '../device-store.ts'
import { askUntil, mayPass } from './ask-until.ts'
import { readFromHost } from './host-keyring.ts'
import { addRemovals } from '../removal-store.ts'
import type { Stores } from '../database.ts'
import { addTry, forgetTries, holdAlone, leftIn, readTries } from './join-tries.ts'
import { openKeptStorage } from './kept-storage.ts'
import { Mailbox } from './mailbox.ts'
import { StorageRefusal } from './storage.ts'
import { VaultStorage } from './vault-storage.ts'

/** What the other device shows: its QR code, or the short code that the user typed. */
export type ShownCode = PairingLink | { shortCode: ShortCode }

/** Why a code leads to no vault. Nothing is kept of one then. */
export type PairingIssue =
  /** The storage of the vault is not the one that serves this site, the only one that it asks. */
  | 'otherOrigin'
  | 'hasVault'
  /** Another tab is pairing this browser. */
  | 'busy'
  /** Nobody shows this code any more, someone else answered it, or the other device gave up. */
  | 'over'
  /** What was answered does not come from whoever shows the code. */
  | 'spoiled'
  /** The storage does not have the vault that the other device signed. The other devices count this one in: the user is to take it out there. */
  | 'notTheVault'
  /** The vault could not be read or kept in time. The other devices count this one in, as above. */
  | 'notKept'
  | 'away'

const platform = 'web'
/** For a storage that let this device in, then goes away. */
const readingMillis = 120_000

/**
 * Meets the device that shows `found`, whose secret this takes over: once this gives a device, both show the same six digits. Nothing is asked of any storage for the code
 * of another one than that of this site. The browser presents itself under a new identifier and new keys each time: a vault may have taken in those of before.
 *
 * `signal` gives it up, which whoever leaves the screen must do: it fails with its reason then, and the other device is told. One attempt at a time, all tabs together.
 */
export async function meet(found: ShownCode, name: string, signal: AbortSignal): Promise<MetDevice | PairingIssue> {
  const held: (() => void)[] = []
  const letGo = () => held.splice(0).reverse().forEach((release) => release())
  let isGiven = false
  if ('secret' in found) held.push(() => found.secret.close())
  try {
    if ('origin' in found && found.origin !== location.origin) return 'otherOrigin'
    const release = await holdAlone()
    if (!release) return 'busy'
    held.push(release)
    if ((await keptKeyrings()).length > 0) return 'hasVault'
    signal.throwIfAborted()
    const keys = await enrolDeviceKeys()
    const self: PairingDevice = { identifier: identifierOf(randomBytes(16)), name, platform, sealingKey: await publicKeyBytes(keys.sealing), signingKey: await publicKeyBytes(keys.signing) }
    await addTry(self.identifier, self.signingKey)
    signal.throwIfAborted()
    const guest = 'secret' in found ? PairingGuest.scan(found, self) : PairingGuest.typing(found.shortCode, location.origin, self)
    held.push(() => guest.close())
    const mailbox = new Mailbox(guest.mailbox, signal)
    held.push(() => void mailbox.close())
    await mailbox.fill('commitment', guest.commitment)
    await mailbox.fill('reveal', guest.reveal(await mailbox.waitFor('response')))
    const agreement = guest.agree()
    held.push(() => agreement.close())
    isGiven = true
    return new MetDevice({ agreement, mailbox, self, keys }, letGo, signal)
  } catch (error) {
    return issueOf(error, signal)
  } finally {
    if (!isGiven) letGo()
  }
}

/** A try that was cut may have left a place in the vault that nobody holds the token of: it is taken out as any other device, by the exchanges that follow. */
async function leaveFormerTries(store: Stores, keyring: Keyring, self: Identifier): Promise<void> {
  const left = leftIn(keyring, await readTries(store))
  left.delete(self)
  await addRemovals(store, left)
  await forgetTries(store)
}

function issueOf(error: unknown, signal: AbortSignal): PairingIssue {
  signal.throwIfAborted()
  if (error instanceof RefusedBytes) return 'spoiled'
  if (error instanceof KeyringMoved) return 'hasVault'
  if (mayPass(error)) return 'away'
  if (error instanceof StorageRefusal && [401, 404, 409].includes(error.status)) return 'over'
  throw error
}

type Meeting = { agreement: GuestAgreement; mailbox: Mailbox; self: PairingDevice; keys: DeviceKeys }

/** The device that answered, whoever that is: only the user can tell, by the `code` that it shows. */
export class MetDevice {
  readonly #meeting: Meeting
  readonly #release: () => void
  readonly #signal: AbortSignal
  readonly #timer: ReturnType<typeof setTimeout>
  /** `joining` lets go by itself: the token may be here already. */
  #state: 'met' | 'joining' | 'over' = 'met'

  /** Lets go of all once `signal` is aborted, or once the time is over, unless the user goes on before. */
  constructor(meeting: Meeting, release: () => void, signal: AbortSignal) {
    this.#meeting = meeting
    this.#release = release
    this.#signal = signal
    this.#timer = setTimeout(this.#giveUp, meeting.mailbox.endsAt - Date.now())
    signal.addEventListener('abort', this.#giveUp)
    if (signal.aborted) this.#giveUp()
  }

  readonly #giveUp = () => {
    if (this.#state === 'met') this.#letGo()
  }

  #letGo(): void {
    this.#state = 'over'
    clearTimeout(this.#timer)
    this.#signal.removeEventListener('abort', this.#giveUp)
    this.#release()
  }

  /** Six digits. */
  get code(): string {
    return this.#meeting.agreement.code
  }

  /** Whether the user has to say on this device too that both show the same code, as after a short code: `join` fails without that yes. */
  get asksUser(): boolean {
    return this.#meeting.agreement.asksUser
  }

  /** When nothing leads to the vault any more, unless the other device let this one in before. */
  get endsAt(): number {
    return this.#meeting.mailbox.endsAt
  }

  /**
   * Makes this browser a device of the vault, once the other one let it in, which this waits for: null when that is done, and its storage is gone on with. The storage gives the
   * token once: from then on this goes to its end, though the user leaves the screen. Nothing is written before the keyring proved to be the one that the other device signed, and
   * the storage is told to refuse the token when nothing is.
   */
  async join(userSaidYes = false): Promise<PairingIssue | null> {
    const { agreement, mailbox } = this.#meeting
    this.#signal.throwIfAborted()
    if (this.#state !== 'met') return 'over'
    this.#state = 'joining'
    try {
      const joined = agreement.join(userSaidYes)
      let token: Secret
      try {
        token = await mailbox.enrol(joined.enrolmentToken)
      } catch (error) {
        return issueOf(error, this.#signal)
      }
      return await this.#start(joined, token)
    } finally {
      this.#letGo()
    }
  }

  async #start(joined: JoinedVault, token: Secret): Promise<PairingIssue | null> {
    const { self, keys } = this.#meeting
    const storage = new VaultStorage(joined.vault, token)
    let issue: PairingIssue | null = 'notKept'
    try {
      const reader = { identifier: self.identifier, recipient: await deviceRecipient(keys.sealing) }
      const signal = AbortSignal.timeout(readingMillis)
      const { taken } = await askUntil(async () => ({ taken: await readFromHost(storage, joined, self, reader, signal) }), signal)
      if (!taken) return (issue = 'notTheVault')
      try {
        await keepKeyring(self.identifier, taken, token, (store, keyring) => leaveFormerTries(store, keyring, self.identifier))
      } finally {
        taken.at(-1)!.close()
      }
      issue = null
      // Whatever comes of the first exchange: the vault is here.
      openKeptStorage().catch(() => {})
      return issue
    } catch {
      return issue
    } finally {
      // Nobody has it from here on.
      const dropped = issue ? storage.dropDevice(self.identifier).catch(() => {}) : Promise.resolve()
      void dropped.then(() => token.close())
    }
  }

  /** The user says that the codes differ. Nothing else is sent, and the other device is told that this is over. */
  refuse(): void {
    this.#giveUp()
  }
}
