import { readClock, FieldWrite, isShared, SetAddition, type Overlay } from './shared/shared.mjs'

/** What the user changed: a field, null to clear it, or an element that is in a set from now on or no longer. */
export type Change = { record: string; field: string; value: string | number | null } | { record: string; element: string; isIn: boolean }

/** Well below the largest entry, 512 KiB with its padding; no change comes near what is left. */
const mostEntryBytes = 384 * 1024

/** `changes`, made at `clock` to what `state` holds. An element already in its set, or already out of it, says nothing. */
export function written(changes: Change[], clock: string, state: Overlay): { fields: FieldWrite[]; entries: SetAddition[] } {
  const fields: FieldWrite[] = []
  const entries: SetAddition[] = []
  const { additions } = state
  for (const change of changes) {
    if ('field' in change) {
      if (typeof change.value === 'number' && !Number.isSafeInteger(change.value)) throw new RangeError('a number is an integer that every device holds')
      if (!isShared(change.record, change.field)) throw new RangeError('this setting is of the device alone')
      fields.push(new FieldWrite(change.record, change.field, change.value, clock))
      continue
    }
    const { record, element, isIn } = change
    const standing = additions.filter((one) => one.record === record && one.element === element && (one.removedAt ?? null) === null)
    if (isIn && standing.length === 0) entries.push(new SetAddition(record, element, clock, null))
    if (!isIn) entries.push(...standing.map(({ tag }) => new SetAddition(record, element, tag, readClock(clock)!.time)))
  }
  return { fields, entries }
}

/** The records of as few entries as hold them. Those of one record go together: the fields of a source are not to be parted. */
export function recordsOfEntries({ fields, entries }: { fields: FieldWrite[]; entries: SetAddition[] }): object[][] {
  const groups = new Map<string, object[]>()
  const add = (record: string, said: object) => groups.set(record, [...(groups.get(record) ?? []), said])
  for (const { record, field, value, clock } of fields) add(record, { record, field, value, clock })
  for (const { record, element, tag, removedAt } of entries) add(record, { record, element, tag, removedAt: removedAt ?? null })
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
