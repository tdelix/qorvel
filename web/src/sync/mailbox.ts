import { readBase64url, type Bytes } from '../crypto/bytes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { Secret } from '../crypto/secret.ts'
import { askUntil } from './ask-until.ts'
import { ask, jsonIn, StorageRefusal } from './storage.ts'

/** What the two devices of a pairing leave for each other, in this order. The device that shows the code fills `response`. */
export type Slot = 'commitment' | 'response' | 'reveal'

const lifeMillis = 300_000
const tokenBytes = 32

/**
 * The mailbox of one pairing, for the device that read its code. Nothing is asked of it once `signal` is aborted, which whoever leaves the
 * screen must do, nor 5 minutes after this one was made: the storage has forgotten it by then. Either way it ends with a refusal, 404 for
 * a mailbox that is gone or was never there.
 */
export class Mailbox {
  readonly #path: string
  readonly #signal: AbortSignal
  readonly #end = Date.now() + lifeMillis

  constructor(identifier: Identifier, signal: AbortSignal) {
    this.#path = `/pairing/${identifier}`
    this.#signal = signal
  }

  /** Leaves `message` in a slot, which takes one only, of 1 024 bytes at most: after a lost answer, `slot_taken` may mean this one. */
  async fill(slot: Exclude<Slot, 'response'>, message: Uint8Array): Promise<void> {
    await this.#whileOpen((signal) => ask({ method: 'PUT', path: `${this.#path}/${slot}`, expected: [204], body: message, signal }))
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
  enrol(enrolmentToken: Secret): Promise<Secret> {
    return this.#whileOpen((signal) => askUntil(() => this.#exchange(enrolmentToken, signal), signal))
  }

  /** Null as long as the other device has not let this one in. */
  async #exchange(enrolmentToken: Secret, signal: AbortSignal): Promise<Secret | null> {
    const { status, bytes } = await ask({ method: 'POST', path: `${this.#path}/enrolment`, expected: [201, 202], token: enrolmentToken, signal })
    if (status === 202) return null
    const { deviceToken } = jsonIn(bytes)
    const token = typeof deviceToken === 'string' ? readBase64url(deviceToken) : null
    if (token?.length !== tokenBytes) throw new StorageRefusal(status)
    return new Secret(token)
  }

  async #whileOpen<Result>(act: (signal: AbortSignal) => Promise<Result>): Promise<Result> {
    this.#signal.throwIfAborted()
    const gone = new StorageRefusal(404, 'not_found')
    const left = this.#end - Date.now()
    if (left <= 0) throw gone
    // The oldest Safari we take has no AbortSignal.any.
    const controller = new AbortController()
    const leave = () => controller.abort(this.#signal.reason)
    const timer = setTimeout(() => controller.abort(gone), left)
    this.#signal.addEventListener('abort', leave)
    try {
      return await act(controller.signal)
    } finally {
      clearTimeout(timer)
      this.#signal.removeEventListener('abort', leave)
    }
  }
}
