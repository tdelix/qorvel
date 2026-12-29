import type { SeenCounters } from '../crypto/keyring-body.ts'
import type { Identifier } from '../crypto/identifier.ts'

/** The entries whose content is held, by author. */
export type HeldCounters = ReadonlyMap<Identifier, SeenCounters>

export const holds = ({ max, gaps }: SeenCounters, counter: number): boolean => counter >= 1 && counter <= max && !gaps.some(([first, last]) => counter >= first && counter <= last)

/** Those of `counters`, in any order. */
export function countersOf(counters: Iterable<number>): SeenCounters {
  const gaps: SeenCounters['gaps'] = []
  let max = 0
  for (const counter of [...counters].sort((one, other) => one - other)) {
    if (counter > max + 1) gaps.push([max + 1, counter - 1])
    max = Math.max(max, counter)
  }
  return { max, gaps }
}

/** Those of either. */
export function joined(one: SeenCounters, other: SeenCounters): SeenCounters {
  const max = Math.max(one.max, other.max)
  const gaps: SeenCounters['gaps'] = []
  for (let next = 1; next <= max; ) {
    const ends = [one, other].filter((held) => holds(held, next)).map((held) => endOfRun(held, next))
    if (ends.length > 0) {
      next = Math.max(...ends) + 1
      continue
    }
    const last = Math.min(...[one, other].map((held) => startOfRun(held, next))) - 1
    gaps.push([next, last])
    next = last + 1
  }
  return { max, gaps }
}

/** Those of `counters` but `left`. */
export function without({ max, gaps }: SeenCounters, left: number): SeenCounters {
  if (!holds({ max, gaps }, left)) return { max, gaps }
  const before = gaps.find(([, last]) => last === left - 1)
  const after = gaps.find(([first]) => first === left + 1)
  const first = before?.[0] ?? left
  if (left === max) return { max: first - 1, gaps: gaps.filter((gap) => gap !== before) }
  const next: SeenCounters['gaps'][number] = [first, after?.[1] ?? left]
  return { max, gaps: [...gaps.filter((gap) => gap !== before && gap !== after), next].sort(([one], [other]) => one - other) }
}

/** Whether all that `seen` holds is in one of `held`. */
export function areHeld(seen: SeenCounters, held: SeenCounters[]): boolean {
  let next = 1
  while (next <= seen.max) {
    const gap = seen.gaps.find(([first, last]) => next >= first && next <= last)
    // To the end of a run, never one by one: whoever writes a snapshot or a keyring says how long it is.
    const ends = gap ? [gap[1]] : held.filter((one) => holds(one, next)).map((one) => endOfRun(one, next))
    if (ends.length === 0) return false
    next = Math.max(...ends) + 1
  }
  return true
}

/** The last counter that follows `from`, which `counters` holds, without a gap. */
const endOfRun = ({ max, gaps }: SeenCounters, from: number): number => (gaps.find(([first]) => first > from)?.[0] ?? max + 1) - 1

/** The first counter that `counters` holds after `from`, which it does not. */
const startOfRun = ({ max, gaps }: SeenCounters, from: number): number => (from > max ? Infinity : gaps.find(([first, last]) => from >= first && from <= last)![1] + 1)
