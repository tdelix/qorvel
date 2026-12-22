import { readBase64url, type Bytes } from '../crypto/bytes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { Secret } from '../crypto/secret.ts'
import { askUntil } from './ask-until.ts'
import { ask, jsonIn, StorageRefusal } from './storage.ts'

/** What the two devices of a pairing leave for each other, in this order. The device that shows the code fills `response`. */
export type Slot = 'commitment' | 'response' | 'reveal'

const tokenBytes = 32

/** Leaves `message` in a slot of `mailbox`, which takes one only, of 1 024 bytes at most: after a lost answer, `slot_taken` may mean this one. */
export async function fillSlot(mailbox: Identifier, slot: Exclude<Slot, 'response'>, message: Uint8Array, signal?: AbortSignal): Promise<void> {
  await ask({ method: 'PUT', path: `/pairing/${mailbox}/${slot}`, expected: [204], body: message, ...(signal && { signal }) })
}

/** Waits for what the other device leaves in a slot. A mailbox that is not known, or no longer, ends the wait with a 404. */
export function waitForSlot(mailbox: Identifier, slot: Slot, signal: AbortSignal): Promise<Bytes> {
  return askUntil(async () => {
    const { status, bytes } = await ask({ method: 'GET', path: `/pairing/${mailbox}/${slot}`, expected: [200, 204], signal })
    return status === 200 ? bytes : null
  }, signal)
}

/**
 * Waits until the other device let this one in, then exchanges the enrolment token, which works once, for the token of this device. The
 * caller closes it. `token_invalid` ends it when the mailbox is gone, or when the answer to an earlier ask was lost: the token is then used
 * up and this device has one nobody knows, so that it can only be paired again under another identifier.
 */
export function enrol(mailbox: Identifier, enrolmentToken: Secret, signal: AbortSignal): Promise<Secret> {
  return askUntil(async () => {
    const { status, bytes } = await ask({ method: 'POST', path: `/pairing/${mailbox}/enrolment`, expected: [201, 202], token: enrolmentToken, signal })
    // 202: not approved yet. Not an error status, so that the browser does not write the address, which holds the mailbox, in its console.
    if (status === 202) return null
    const { deviceToken } = jsonIn(bytes)
    const token = typeof deviceToken === 'string' ? readBase64url(deviceToken) : null
    if (token?.length !== tokenBytes) throw new StorageRefusal(status)
    return new Secret(token)
  }, signal)
}
