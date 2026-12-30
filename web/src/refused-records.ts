import type { Identifier } from './crypto/identifier.ts'
import type { Keyring } from './crypto/keyring.ts'
import { isShared, recordRules, type FieldWrite, type Overlay } from './shared/shared.mjs'
import { holds, without, type HeldCounters } from './sync/counters.ts'
import type { ReadEntry } from './sync/entry-reader.ts'
import { readRecords, type ReceivedRecords } from './sync/records.ts'

/**
 * What was left out here of what others wrote, for no device can keep it: this browser would otherwise publish a snapshot that all of them refuse. What of it a device can keep is in the
 * state. `rules`: those that refused it, for another version may take it.
 */
export type Refused = {
  rules: number
  /** The entries that said it. They count as read, and nothing that is published stands for them. */
  entries: { author: Identifier; counter: number }[]
  /** Who made the snapshots that said it. */
  snapshots: Identifier[]
}

export const nothingRefused = (): Refused => ({ rules: recordRules.get(), entries: [], snapshots: [] })

export const merged = (state: Overlay, { fields, entries }: ReceivedRecords): Overlay => state.mergedWith(fields.filter(({ record, field }) => isShared(record, field)), entries)

const recordsIn = (fields: FieldWrite[]): string[] => [...new Set(fields.map(({ record }) => record))]

/** `state` with those of `said` that can be kept: all that is said there of one record goes together. `left` names the others, which stay as they were. */
export function takenIn(state: Overlay, said: ReceivedRecords): { state: Overlay; left: string[] } {
  const all = merged(state, said)
  const left = new Set(all.refused(recordsIn(said.fields)))
  if (left.size === 0) return { state: all, left: [] }
  return { state: merged(state, { fields: said.fields.filter(({ record }) => !left.has(record)), entries: said.entries }), left: [...left] }
}

/** `state` with what `read` says, one entry after the other when something of it is to be left out, and the entries that said that. */
export function entriesTakenIn(state: Overlay, read: ReadEntry[]): { state: Overlay; refused: ReadEntry[] } {
  const all = takenIn(state, readRecords(read.flatMap(({ records }) => records)))
  if (all.left.length === 0) return { state: all.state, refused: [] }
  const refused: ReadEntry[] = []
  for (const entry of read) {
    const taken = takenIn(state, readRecords(entry.records))
    state = taken.state
    if (taken.left.length > 0) refused.push(entry)
  }
  return { state, refused }
}

/** What is still left out once `covered` came whole: whoever made that could keep it. */
export const refusedAfter = ({ rules, entries }: Refused, covered: HeldCounters): Refused => ({
  rules,
  entries: entries.filter(({ author, counter }) => !covered.has(author) || !holds(covered.get(author)!, counter)),
  snapshots: [],
})

/** `held` but what was left out of it. */
export function heldBut(held: HeldCounters, { entries }: Refused): HeldCounters {
  const left = new Map(held)
  for (const { author, counter } of entries) if (left.has(author)) left.set(author, without(left.get(author)!, counter))
  return left
}

/** Whether something was left out that a device with a place in the vault wrote. One that has none any more holds nobody back: it could do so for ever. */
export const isHeldBack = ({ entries, snapshots }: Refused, keyring: Keyring): boolean =>
  [...entries.map(({ author }) => author), ...snapshots].some((author) => keyring.body.devices.some(({ identifier, seen }) => identifier === author && !seen))
