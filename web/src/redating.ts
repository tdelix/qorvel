import { clockAfter, latestTime } from './clock.ts'
import type { Identifier } from './crypto/identifier.ts'
import { Clock, emptyOverlay, FieldWrite, readClock, SetAddition, type Overlay } from './shared/shared.mjs'
import type { ReceivedRecords } from './sync/records.ts'

export type Redated = {
  /** What each entry says now, null for one that stays as it was. */
  entries: (ReceivedRecords | null)[]
  /** The latest clock value of all that is known to the storage, once it has these entries too. */
  settled: string | null
  /** The state with the same dates as the entries. */
  inState(state: Overlay): Overlay
}

/**
 * Gives a date of now to what `waiting`, the entries of this device that the storage has not, say of later: its clock was ahead, and they would win over the changes of the
 * others for as long. They stay in their order. What was written over something that came from the storage, and that is of later too, stays after it: `settled` is the
 * latest of what came from there or was sent. Nothing sent is ever dated again, whatever became of the answer. `skewMillis` is known to be small.
 */
export function redate(waiting: ReceivedRecords[], settled: string | null, skewMillis: number | null, self: Identifier): Redated {
  const latest = latestTime(skewMillis)
  const settledTime = settled === null ? 0 : readClock(settled)!.time
  const isAhead = (time: number) => time > latest && time > settledTime
  const dates = new Map<string, string>()
  let last = settled
  for (const clock of [...new Set(waiting.flatMap(clocksOf))].sort()) {
    if (settled !== null && clock <= settled) continue
    last = readClock(clock)!.time > latest ? clockAfter([last], self) : clock
    dates.set(clock, last)
  }
  const now = Date.now()
  const again = ({ fields, entries }: ReceivedRecords): ReceivedRecords => ({
    fields: fields.map(({ record, field, value, clock }) => new FieldWrite(record, field, value, dates.get(clock) ?? clock)),
    entries: entries.map(({ record, element, tag, removedAt }) => new SetAddition(record, element, dates.get(tag) ?? tag, isAhead(removedAt ?? 0) ? now : removedAt)),
  })
  const isChanged = ({ fields, entries }: ReceivedRecords) =>
    [...fields.map(({ clock }) => clock), ...entries.map(({ tag }) => tag)].some((clock) => (dates.get(clock) ?? clock) !== clock) || entries.some(({ removedAt }) => isAhead(removedAt ?? 0))
  const entries = waiting.map((said) => (isChanged(said) ? again(said) : null))
  return {
    entries,
    settled: latestClock(settled, waiting.map((said, index) => entries[index] ?? said)),
    inState(state) {
      const { fields, entries } = again({ fields: state.writes, entries: state.additions })
      return emptyOverlay().mergedWith(fields, entries)
    },
  }
}

/** The latest of `former` and of all that `said` is dated of. */
export const latestClock = (former: string | null, said: ReceivedRecords[]): string | null =>
  said.flatMap((one) => [...clocksOf(one), ...one.entries.flatMap(removalOf)]).reduce((one, other) => (one !== null && one > other ? one : other), former)

const clocksOf = ({ fields, entries }: ReceivedRecords): string[] => [...fields.map(({ clock }) => clock), ...entries.map(({ tag }) => tag)]

/** What comes after everything of the time of the removal. */
const removalOf = ({ removedAt }: SetAddition): string[] => (removedAt === null || removedAt === undefined ? [] : [new Clock(removedAt, 2 ** 31 - 1, '').text])
