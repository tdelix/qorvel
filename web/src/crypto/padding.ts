import { RefusedBytes } from './refused.ts'
import type { Bytes } from './bytes.ts'

/** First byte of a padding, before its zeros. */
export const paddingMark = 0x80

/** The lengths that sealed data may have, in ascending order: the storage learns which one, not the length of the data. */
export type Tiers = readonly number[]

/** Journal entries, headers of snapshots and private part of a keyring. */
export const entryTiers: Tiers = [256, 1024, ...Array.from({ length: 8 }, (_, index) => 4096 << index)]
/** Attachments: up to 1 MiB, then a tier for each MiB, 50 at most. */
export const attachmentTiers: Tiers = [...Array.from({ length: 5 }, (_, index) => 65_536 << index), ...Array.from({ length: 49 }, (_, index) => (index + 2) * 1_048_576)]

/** The smallest tier that holds `size` bytes and at least one of padding; undefined when none does. */
export const tierAbove = (tiers: Tiers, size: number): number | undefined => tiers.find((tier) => tier > size)

/** `data`, the byte 80, then zeros up to a tier. Refused when it fits none. */
export function pad(data: Uint8Array, tiers: Tiers): Bytes {
  const tier = tierAbove(tiers, data.length)
  if (tier === undefined) throw new RefusedBytes('tooLarge')
  const padded = new Uint8Array(tier)
  padded.set(data)
  padded[data.length] = paddingMark
  return padded
}

/** What `pad` was given. Any other padding is refused, a tier larger than needed too: one content has one padded form. */
export function unpad(padded: Bytes, tiers: Tiers): Bytes {
  let size = padded.length - 1
  while (size >= 0 && padded[size] === 0) size--
  if (padded[size] !== paddingMark || tierAbove(tiers, size) !== padded.length) throw new RefusedBytes('padding')
  return padded.slice(0, size)
}
