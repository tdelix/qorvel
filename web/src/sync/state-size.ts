import { recordsOfEntry } from '../changes.ts'
import { mostStateBytes } from '../crypto/snapshot.ts'
import type { Overlay } from '../shared/shared.mjs'

/** From there on, the user is told that the vault is soon too large. */
const heavyStateBytes = (mostStateBytes * 3) / 4

/** More than what stands around the texts of a record: the names of its fields, its clock value and its device. */
const mostAround = 160
/** What a unit of a text takes at most: `\u001f` for one. */
const mostOfUnit = 6

/**
 * Whether a snapshot can hold `shared`: `tooLarge` when none can be published, `nearly` when it soon will be so. The storage then deletes nothing of the journal any more, and ends up
 * full. Null when there is room, which most often shows without writing it whole.
 */
export function sizeOf(shared: Pick<Overlay, 'writes' | 'additions'>): 'nearly' | 'tooLarge' | null {
  const { writes, additions } = shared
  let units = 0
  for (const { record, field, value } of writes) units += record.length + field.length + (typeof value === 'string' ? value.length : 0)
  for (const { record, element } of additions) units += record.length + element.length
  if (units * mostOfUnit + (writes.length + additions.length) * mostAround <= heavyStateBytes) return null
  const bytes = new TextEncoder().encode(JSON.stringify(recordsOfEntry({ fields: writes, entries: additions }))).length
  if (bytes > mostStateBytes) return 'tooLarge'
  return bytes > heavyStateBytes ? 'nearly' : null
}
