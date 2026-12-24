import { readClock, FieldWrite, isShared, SetAddition, type Overlay } from './shared/shared.mjs'
import type { ReceivedRecords } from './sync/records.ts'

/** What the user changed: a field, null to clear it, or an element that is in a set from now on or no longer. */
export type Change = { record: string; field: string; value: string | number | null } | { record: string; element: string; isIn: boolean }

/** Well below the largest entry, 512 KiB with its padding; no change comes near what is left. */
const mostEntryBytes = 384 * 1024

/**
 * `changes`, made one after the other to what `state` holds, at the clock values that `nextClock` gives. The fields of a record that follow each other have one: no device
 * takes a part of them. Each addition has its own: it is told from the others by its tag, whichever source it is of. An element already in its set, or already out of it,
 * says nothing.
 */
export function written(changes: Change[], nextClock: () => string, state: Overlay): ReceivedRecords {
  const fields: FieldWrite[] = []
  const entries: SetAddition[] = []
  const standing = new Map<string, Set<string>>()
  const tagsOf = (record: string, element: string): Set<string> => {
    const name = JSON.stringify([record, element])
    return standing.get(name) ?? standing.set(name, new Set()).get(name)!
  }
  if (changes.some((change) => 'element' in change)) for (const { record, element, tag, removedAt } of state.additions) if ((removedAt ?? null) === null) tagsOf(record, element).add(tag)
  let together: { record: string; clock: string; fields: Set<string> } | null = null
  for (const change of changes) {
    if ('field' in change) {
      if (typeof change.value === 'number' && !Number.isSafeInteger(change.value)) throw new RangeError('a number is an integer that every device holds')
      if (!isShared(change.record, change.field)) throw new RangeError('this setting is of the device alone')
      if (!together || together.record !== change.record || together.fields.has(change.field)) together = { record: change.record, clock: nextClock(), fields: new Set() }
      together.fields.add(change.field)
      fields.push(new FieldWrite(change.record, change.field, change.value, together.clock))
      continue
    }
    together = null
    const clock = nextClock()
    const { record, element, isIn } = change
    const tags = tagsOf(record, element)
    if (isIn && tags.size === 0) {
      entries.push(new SetAddition(record, element, clock, null))
      tags.add(clock)
    } else if (!isIn) {
      entries.push(...[...tags].map((tag) => new SetAddition(record, element, tag, readClock(clock)!.time)))
      tags.clear()
    }
  }
  return { fields, entries }
}

/** The records as an entry says them. */
export const recordsOfEntry = ({ fields, entries }: ReceivedRecords): { record: string }[] => [
  ...fields.map(({ record, field, value, clock }) => ({ record, field, value: value ?? null, clock })),
  ...entries.map(({ record, element, tag, removedAt }) => ({ record, element, tag, removedAt: removedAt ?? null })),
]

/** The records of as few entries as hold them, in their order. The fields of a source, of its file or of its index, are not to be parted: they go together. */
export function recordsOfEntries(said: ReceivedRecords): object[][] {
  const groups = new Map<string, object[]>()
  for (const [at, one] of recordsOfEntry(said).entries()) {
    const name = /^source(_file|_index)?\//.test(one.record) ? one.record : `${at}`
    const group = groups.get(name)
    if (group) group.push(one)
    else groups.set(name, [one])
  }
  const all: object[][] = []
  let size = 0
  for (const group of groups.values()) {
    const length = new TextEncoder().encode(JSON.stringify(group)).length
    if (all.length === 0 || size + length > mostEntryBytes) {
      all.push([])
      size = 0
    }
    all.at(-1)!.push(...group)
    size += length
  }
  return all
}
