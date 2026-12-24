import type { Change } from '../changes.ts'
import type { Overlay } from '../shared/shared.mjs'

/**
 * What of `undo` is still to be made, `made` being the state that its gesture left: what another device changed since is theirs, even when they made the same of it. Null when
 * nothing is left of it. A group or a playlist that was made, and in which another device put a channel since, is not deleted: it loses the channels it was made with, but for those.
 */
export function undoOf(undo: Change[], made: Overlay): (now: Overlay) => Change[] | null {
  const left = marksOf(undo, made)
  return (now) => {
    const marks = marksOf(undo, now)
    const still = undo.filter((_, at) => marks[at] === left[at]).flatMap((change) => (isDeletion(change) ? deletionOf(change, made, now) : [change]))
    return still.length === 0 && undo.length > 0 ? null : still
  }
}

/** Only the undoing of a new group, or of a new playlist, takes its name away. */
const isDeletion = (change: Change) => 'field' in change && change.field === 'name' && change.value === null && /^(personal_group|playlist)\//.test(change.record)

/** What is left of the deletion of a group, or of a playlist, that was `made`. */
function deletionOf(deletion: Change, made: Overlay, now: Overlay): Change[] {
  const { record } = deletion
  const outOf = (elements: string[]) => elements.map((element) => ({ record, element, isIn: false }))
  const there = now.elementsOf(record)
  const [before, after] = [marksOf(outOf(there), made), marksOf(outOf(there), now)]
  const ours = there.filter((_, at) => before[at] === after[at])
  return ours.length === there.length ? [deletion] : outOf(ours)
}

const nameOf = (record: string, its: string) => JSON.stringify([record, its])

/** For each of `changes`, who wrote last what it is about: the time of a field, or every addition of an element with when it was taken out. */
function marksOf(changes: Change[], { writes, additions }: Overlay): string[] {
  const asked = new Map(changes.map((change) => [nameOf(change.record, 'field' in change ? change.field : change.element), [] as string[]]))
  if (changes.some((change) => 'field' in change)) for (const { record, field, clock } of writes) asked.get(nameOf(record, field))?.push(clock)
  if (changes.some((change) => 'element' in change)) for (const { record, element, tag, removedAt } of additions) asked.get(nameOf(record, element))?.push(`${tag} ${removedAt ?? ''}`)
  return changes.map((change) => asked.get(nameOf(change.record, 'field' in change ? change.field : change.element))!.sort().join())
}
