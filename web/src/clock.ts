import type { Identifier } from './crypto/identifier.ts'
import { nextClock } from './shared/shared.mjs'

/** No device is at an earlier time: one that says so lost it, and has it back once it reaches the network. */
const earliest = Date.UTC(2026, 11, 1)
/** How far from the time of the storage a device may write. */
const mostSkewMillis = 5 * 60_000

/** The clock of this device is wrong: what it would write now would win over the changes of the others for as long, or lose to them all. Nothing was written. */
export class WrongClock extends Error {
  override readonly name = 'WrongClock'

  constructor() {
    super('the clock of this device is wrong')
  }
}

/** Fails when the last contact with the storage, if any, measured a clock too far from its own. */
export function checkSkew(skewMillis: number | null): void {
  if (skewMillis !== null && Math.abs(skewMillis) > mostSkewMillis) throw new WrongClock()
}

/** The latest time that a device may write now, by the clock of the storage: `skewMillis` is how far ahead of this one it is, null when nothing said so. */
export const latestTime = (skewMillis: number | null): number => Date.now() + (skewMillis ?? 0) + mostSkewMillis

/** The clock value that `device` goes on with, after all those `seen`. */
export function clockAfter(seen: (string | null)[], device: Identifier): string {
  const { text } = nextClock(Date.now(), earliest, seen.filter((clock) => clock !== null), nameInClocks(device))
  if (text === null || text === undefined) throw new WrongClock()
  return text
}

/** As every device writes it in a clock value. */
export const nameInClocks = (device: Identifier): string => device.replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5')
