import type { Change } from '../changes.ts'
import type { Overlay } from '../shared/shared.mjs'

/** `isWhole` unless another device changed some of what is taken back. */
export type Still = { changes: Change[]; isWhole: boolean }

/**
 * What of `undo` is still to be made, `made` being the state that its gesture left: what another device changed since is theirs, even when they made the same of it. Null when
 * nothing is left of it. A group or a playlist that was made, and in which another device put a channel since, is not deleted: it loses the channels it was made with, but for those.
 */
export function undoOf(undo: Change[], made: Overlay): (now: Overlay) => Still | null {
  const left = marksOf(undo, made)
  return (now) => {
    const marks = marksOf(undo, now)
    const still = undo.map((change, at): Still => (isDeletion(change) ? deletionOf(change, made, now) : { changes: marks[at] === left[at] ? [change] : [], isWhole: marks[at] === left[at] }))
    const [changes, isWhole] = [still.flatMap(({ changes }) => changes), still.every(({ isWhole }) => isWhole)]
    return changes.length === 0 && !isWhole ? null : { changes, isWhole }
  }
}

/** Only the undoing of a new group, or of a new playlist, takes its name away. */
const isDeletion = (change: Change) => 'field' in change && change.field === 'name' && change.value === null && /^(personal_group|playlist)\//.test(change.record)

/** What is left of the deletion of a group, or of a playlist, that was `made`. */
function deletionOf(deletion: Change, made: Overlay, now: Overlay): Still {
  const { record } = deletion
  const [kind, profile, id] = record.split('/')
  // A playlist has the places of its channels in its own record.
  const ours = new Set([record, `order/${profile}/${kind}/${id}`])
  const fieldsOf = ({ writes }: Overlay) => new Map(writes.filter((write) => ours.has(write.record)).map((write) => [nameOf(write.record, write.field), write]))
  const [before, after] = [fieldsOf(made), fieldsOf(now)]
  const name = nameOf(record, 'name')
  // Another device deleted it: it is as it was to be.
  if ((after.get(name)?.value ?? null) === null) return { changes: [], isWhole: true }
  if (after.get(name)!.clock !== before.get(name)?.clock) return { changes: [], isWhole: false }
  const outOf = (elements: string[]) => elements.map((element) => ({ record, element, isIn: false }))
  const there = now.elementsOf(record)
  const [marks, marksNow] = [marksOf(outOf(there), made), marksOf(outOf(there), now)]
  const added = there.filter((_, at) => marks[at] === marksNow[at])
  if (added.length < there.length) return { changes: outOf(added), isWhole: false }
  return { changes: [deletion], isWhole: [...after].every(([its, { clock }]) => clock === before.get(its)?.clock) }
}

const nameOf = (record: string, its: string) => JSON.stringify([record, its])

/** For each of `changes`, who wrote last what it is about: the time of a field, or every addition of an element with when it was taken out. */
function marksOf(changes: Change[], { writes, additions }: Overlay): string[] {
  const asked = new Map(changes.map((change) => [nameOf(change.record, 'field' in change ? change.field : change.element), [] as string[]]))
  if (changes.some((change) => 'field' in change)) for (const { record, field, clock } of writes) asked.get(nameOf(record, field))?.push(clock)
  if (changes.some((change) => 'element' in change)) for (const { record, element, tag, removedAt } of additions) asked.get(nameOf(record, element))?.push(`${tag} ${removedAt ?? ''}`)
  return changes.map((change) => asked.get(nameOf(change.record, 'field' in change ? change.field : change.element))!.sort().join())
}
