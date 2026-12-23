/**
 * What the journal holds under a later vault key than that of the keyring in force: this device goes on without it, and reads the journal again from there
 * once it has that key. Nothing proves the epoch that is said: whoever writes to the storage may say any.
 */
export type LaterKey = {
  /** The lowest epoch that is waited for. */
  epoch: number
  /** How far the journal was read before the first thing that waits, null for its beginning. */
  position: string | null
}

/** `waiting`, once something of `epoch` was met after `position`, which is how far the journal is read. */
export const waitingFor = (waiting: LaterKey | null, epoch: number, position: string | null): LaterKey =>
  waiting && waiting.epoch <= epoch ? waiting : { epoch, position: waiting ? waiting.position : position }

/** Whether a keyring of `epoch` has a key that is waited for: the journal is then read again from where that says. */
export const isThere = (waiting: LaterKey | null, epoch: number): waiting is LaterKey => waiting !== null && waiting.epoch <= epoch
