/**
 * What the journal holds under a later vault key than that of the keyring in force: this device goes on without it, and reads the journal again from there
 * once it has that key. Nothing proves the epoch that is said: whoever writes to the storage may say any.
 */
export type LaterKey = {
  /** The lowest epoch that is waited for. */
  epoch: number
  /** How far the journal was read before the first thing that waits, null for its beginning. */
  position: string | null
  /** When the first thing that waits was met. */
  since: number
}

/** The epoch may be one that nobody ever had: nothing is held up for it any longer than that. */
const longestMillis = 30 * 24 * 3_600_000

/** `waiting`, once something of `epoch` was met at `now` after `position`, which is how far the journal is read. */
export const waitingFor = (waiting: LaterKey | null, epoch: number, position: string | null, now: number): LaterKey =>
  waiting && waiting.epoch <= epoch ? waiting : { epoch, position: waiting ? waiting.position : position, since: waiting?.since ?? now }

/** Whether what waits did so for too long at `now`: it is read if its key comes all the same, and is said to be missing no more. */
export const isGivenUp = (waiting: LaterKey | null, now: number): boolean => waiting !== null && now - waiting.since >= longestMillis

/** Whether a keyring of `epoch` has a key that is waited for: the journal is then read again from where that says. */
export const isThere = (waiting: LaterKey | null, epoch: number): waiting is LaterKey => waiting !== null && waiting.epoch <= epoch
