import { randomBytes, type Bytes } from '../crypto/bytes.ts'
import { sha256 } from '../crypto/hash.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { Secret } from '../crypto/secret.ts'
import { askUntil } from './ask-until.ts'
import { pace } from './storage-pace.ts'
import { ask, deviceTokenIn, StorageRefusal, type Asked } from './storage.ts'

/** What the two devices of a pairing leave for each other, in this order. The device that shows the code fills `response`. */
export type Slot = 'commitment' | 'response' | 'reveal'

const lifeMillis = 300_000
const closingMillis = 5_000

/**
 * The mailbox of one pairing, for the device that read its code. Nothing is asked of it once `signal` is aborted, which whoever leaves the
 * screen must do, nor 5 minutes after this one was made: the storage has forgotten it by then. Either way it ends with a refusal, 404 for
 * a mailbox that is gone or was never there.
 *
 * Once this device left its commitment in it, whatever ends the pairing before it has its token closes the mailbox, for the other device to know at once: an
 * ask that fails, the time that is over, `signal`, or `close`, for what the storage knows nothing of.
 */
export class Mailbox {
  readonly #path: string
  readonly #signal: AbortSignal
  /** The storage has forgotten it by then. */
  readonly endsAt = Date.now() + lifeMillis
  /** Known to nobody but this page: the storage has its hash. */
  readonly #closeToken = new Secret(randomBytes(32))
  /** `begun` once the storage may have the commitment. */
  #state: 'new' | 'begun' | 'over' = 'new'
  /** While the first message is on its way: whether the storage may have taken it. */
  #commitment: Promise<boolean> | null = null

  constructor(identifier: Identifier, signal: AbortSignal) {
    this.#path = `/pairing/${identifier}`
    this.#signal = signal
    signal.addEventListener('abort', () => void this.close(), { once: true })
  }

  /** Leaves `message` in a slot, which takes one only, of 1 024 bytes at most: after a lost answer, `slot_taken` may mean this one. */
  async fill(slot: Exclude<Slot, 'response'>, message: Uint8Array): Promise<void> {
    const asked: Asked = { method: 'PUT', path: `${this.#path}/${slot}`, expected: [204], body: message }
    if (slot === 'reveal') return void (await this.#whileOpen((signal) => ask({ ...asked, signal })))
    // The user is there, and waits.
    pace.askAgain()
    const closeTokenHash = this.#closeToken.read((token) => sha256(token))
    await this.#whileOpen((signal) => {
      this.#state = 'begun'
      // It goes to its end whatever `signal` says: the storage may have it already, and what closes the mailbox is to come after it.
      const sent = ask({ ...asked, closeTokenHash })
      this.#commitment = sent.then(() => true, (error) => !(error instanceof StorageRefusal)).finally(() => (this.#commitment = null))
      return Promise.race([sent, new Promise<never>((_, reject) => signal.addEventListener('abort', () => reject(signal.reason)))])
    })
  }

  /** Waits for what the other device leaves in a slot. */
  waitFor(slot: Slot): Promise<Bytes> {
    return this.#whileOpen((signal) =>
      askUntil(async () => {
        const { status, bytes } = await ask({ method: 'GET', path: `${this.#path}/${slot}`, expected: [200, 204], signal })
        return status === 200 ? bytes : null
      }, signal),
    )
  }

  /**
   * Waits until the other device let this one in, then exchanges the enrolment token, which works once, for the token of this device. The
   * caller closes it. `token_invalid` ends it when the mailbox is gone, or when the answer to an earlier ask was lost: the token is then
   * used up and this device has one nobody knows, so that it can only be paired again under another identifier.
   */
  async enrol(enrolmentToken: Secret): Promise<Secret> {
    const deviceToken = await this.#whileOpen((signal) => askUntil(() => this.#exchange(enrolmentToken, signal), signal))
    this.#finish()
    return deviceToken
  }

  /** Gives the pairing up: the user says no, or leaves, or what the other device left is not what it should be. It never fails, and the mailbox goes by itself when the storage does not hear of it. */
  async close(): Promise<void> {
    // One that is over closes its token by itself.
    if (this.#state === 'over') return
    if (this.#state === 'new') return this.#finish()
    this.#state = 'over'
    const commitment = this.#commitment
    if (!(await this.#delete()) && (await commitment)) await this.#delete()
    this.#closeToken.close()
  }

  /** False when the mailbox was not there, or when nobody knows. */
  #delete(): Promise<boolean> {
    return ask({ method: 'DELETE', path: this.#path, expected: [204], token: this.#closeToken, timeoutMillis: closingMillis, isKeptAlive: true }).then(() => true, () => false)
  }

  #finish(): void {
    this.#state = 'over'
    this.#closeToken.close()
  }

  /** Null as long as the other device has not let this one in. */
  async #exchange(enrolmentToken: Secret, signal: AbortSignal): Promise<Secret | null> {
    const { status, bytes } = await ask({ method: 'POST', path: `${this.#path}/enrolment`, expected: [201, 202], token: enrolmentToken, signal })
    return status === 202 ? null : deviceTokenIn(bytes, status)
  }

  async #whileOpen<Result>(act: (signal: AbortSignal) => Promise<Result>): Promise<Result> {
    this.#signal.throwIfAborted()
    const gone = new StorageRefusal(404, 'not_found')
    const left = this.endsAt - Date.now()
    if (left <= 0) void this.close()
    if (this.#state === 'over') throw gone
    const isFirst = this.#state === 'new'
    // The oldest Safari we take has no AbortSignal.any.
    const controller = new AbortController()
    const leave = () => controller.abort(this.#signal.reason)
    const timer = setTimeout(() => controller.abort(gone), left)
    this.#signal.addEventListener('abort', leave)
    try {
      return await act(controller.signal)
    } catch (error) {
      const isGone = error !== gone && error instanceof StorageRefusal && (error.is(404, 'not_found') || error.is(401, 'token_invalid'))
      const isOfAnother = isFirst && error instanceof StorageRefusal && error.is(409, 'slot_taken')
      if (isGone || isOfAnother) this.#finish()
      else void this.close()
      throw error
    } finally {
      clearTimeout(timer)
      this.#signal.removeEventListener('abort', leave)
    }
  }
}
