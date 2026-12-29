import { expect, test } from 'vitest'
import { written, type Change } from '../changes.ts'
import { merged } from '../refused-records.ts'
import { emptyOverlay, SetAddition, type Overlay } from '../shared/shared.mjs'
import { undoOf } from './undo.ts'

let last = 0
const clock = (device: string) => `000000000000001:${String(++last).padStart(10, '0')}:${device}`
const make = (state: Overlay, changes: Change[], device = 'here') => merged(state, written(changes, () => clock(device), state))

const hidden = 'hidden/viewer'
const favourites = 'favorites/viewer'
const order = 'order/viewer/favorites'
const isIn = (record: string, element: string, isIn: boolean): Change => ({ record, element, isIn })
const field = (record: string, name: string, value: string | null): Change => ({ record, field: name, value })
const holds = (state: Overlay, record: string) => [...state.elementsOf(record)].sort()
const valueOf = ({ writes }: Overlay, record: string, name: string) => writes.find((write) => write.record === record && write.field === name)?.value ?? null

/** What is there once a gesture is made, `elsewhere` comes from another device, and the gesture is taken back. */
function afterUndo(start: Overlay, { changes, undo }: { changes: Change[]; undo: Change[] }, elsewhere: Change[] = []) {
  const made = make(start, changes)
  const still = undoOf(undo, made)
  const now = make(made, elsewhere, 'phone')
  const left = still(now)
  return { left, state: left ? make(now, left.changes) : now }
}

const hide = { changes: ['a', 'b', 'c'].map((name) => isIn(hidden, name, true)), undo: ['a', 'b', 'c'].map((name) => isIn(hidden, name, false)) }

test('what nobody touched since is taken back whole', () => {
  const { left, state } = afterUndo(emptyOverlay(), hide)
  expect(left).toEqual({ changes: hide.undo, isWhole: true })
  expect(holds(state, hidden)).toEqual([])
})

test('what another device hid too stays hidden, and the rest comes back', () => {
  const start = emptyOverlay()
  const made = make(start, hide.changes)
  // Neither knew of the other: there are two additions of it.
  const now = made.mergedWith([], [new SetAddition(hidden, 'b', clock('phone'), null)])
  const left = undoOf(hide.undo, made)(now)!
  expect(left).toEqual({ changes: [isIn(hidden, 'a', false), isIn(hidden, 'c', false)], isWhole: false })
  expect(holds(make(now, left.changes), hidden)).toEqual(['b'])
})

test('what another device showed again, then hid, is hidden by it', () => {
  const { state } = afterUndo(emptyOverlay(), hide, [isIn(hidden, 'b', false), isIn(hidden, 'b', true)])
  expect(holds(state, hidden)).toEqual(['b'])
})

test('what another device took out as well is not put back', () => {
  const start = make(emptyOverlay(), ['a', 'b'].map((name) => isIn(favourites, name, true)))
  const gesture = { changes: ['a', 'b'].map((name) => isIn(favourites, name, false)), undo: ['a', 'b'].map((name) => isIn(favourites, name, true)) }
  const made = make(start, gesture.changes)
  const tag = start.additions.find(({ element }) => element === 'a')!.tag
  const now = made.mergedWith([], [new SetAddition(favourites, 'a', tag, 9)])
  expect(undoOf(gesture.undo, made)(now)!.changes).toEqual([isIn(favourites, 'b', true)])
  // Nor one that it put back, then took out.
  expect(holds(afterUndo(start, gesture, [isIn(favourites, 'b', true), isIn(favourites, 'b', false)]).state, favourites)).toEqual(['a'])
})

test('a name or a place that another device gave since stays', () => {
  const start = make(emptyOverlay(), [field(order, 'a', 'B'), field(order, 'b', 'C')])
  const move = { changes: [field(order, 'a', 'X'), field(order, 'b', 'Y')], undo: [field(order, 'a', 'B'), field(order, 'b', 'C')] }
  const { left, state } = afterUndo(start, move, [field(order, 'b', 'M')])
  expect(left).toEqual({ changes: [field(order, 'a', 'B')], isWhole: false })
  expect([valueOf(state, order, 'a'), valueOf(state, order, 'b')]).toEqual(['B', 'M'])
  // The same one, given again, is theirs too.
  expect(afterUndo(start, move, [field(order, 'b', 'Y')]).left!.changes).toEqual([field(order, 'a', 'B')])
})

test('what the undoing says of what the gesture did not write is held to the same', () => {
  // A favourite taken out keeps its place: it is told again where it was.
  const start = make(emptyOverlay(), [isIn(favourites, 'a', true), field(order, 'a', 'B')])
  const gesture = { changes: [isIn(favourites, 'a', false)], undo: [isIn(favourites, 'a', true), field(order, 'a', 'B')] }
  expect(afterUndo(start, gesture).left!.changes).toEqual(gesture.undo)
  expect(afterUndo(start, gesture, [field(order, 'a', 'M')]).left!.changes).toEqual([isIn(favourites, 'a', true)])
  // One that had none has none to be told.
  expect(undoOf([field(order, 'z', null)], start)(start)!.changes).toEqual([field(order, 'z', null)])
})

test('there is no taking back what others changed whole, and nothing to take back is not that', () => {
  const group = 'personal_group/viewer/mine'
  const start = make(emptyOverlay(), [field(group, 'name', 'Mine')])
  const rename = { changes: [field(group, 'name', 'Ours')], undo: [field(group, 'name', 'Mine')] }
  // It was deleted: a name would bring it back.
  expect(afterUndo(start, rename, [field(group, 'name', null)]).left).toBeNull()
  expect(undoOf([], start)(start)).toEqual({ changes: [], isWhole: true })
})

const evening = 'personal_group/viewer/made'
/** A group that was just made with these channels. The list reads its members under its name: without one, it is deleted. */
const creationOf = (...names: string[]) => ({
  changes: [field(evening, 'name', 'Evening'), field(evening, 'position', 'V'), ...names.map((name) => isIn(evening, name, true))],
  undo: [field(evening, 'name', null)],
})

const deletion = field(evening, 'name', null)

test('a new group that nobody touched is deleted, and so is one that another device only took a channel out of', () => {
  const whole = { changes: [deletion], isWhole: true }
  expect(afterUndo(emptyOverlay(), creationOf('a', 'b')).left).toEqual(whole)
  expect(afterUndo(emptyOverlay(), creationOf('a', 'b'), [isIn(evening, 'b', false)]).left).toEqual(whole)
  expect(afterUndo(emptyOverlay(), creationOf('a'), [isIn(evening, 'c', true), isIn(evening, 'c', false)]).left).toEqual(whole)
})

test('one that another device moved, or put in another order, is deleted, and it is told that they did something of it', () => {
  const inPart = { changes: [deletion], isWhole: false }
  expect(afterUndo(emptyOverlay(), creationOf('a', 'b'), [field(evening, 'position', 'M')]).left).toEqual(inPart)
  expect(afterUndo(emptyOverlay(), creationOf('a', 'b'), [field('order/viewer/personal_group/made', 'a', 'M')]).left).toEqual(inPart)
  // The order of another group, or for another profile, is not its own.
  expect(afterUndo(emptyOverlay(), creationOf('a'), [field('order/other/personal_group/made', 'a', 'M'), field(order, 'a', 'M')]).left!.isWhole).toBe(true)
})

test('one that another device renamed is left to it', () => {
  const { left, state } = afterUndo(emptyOverlay(), creationOf('a'), [field(evening, 'name', 'Night')])
  expect([left, valueOf(state, evening, 'name'), holds(state, evening)]).toEqual([null, 'Night', ['a']])
})

test('one that another device deleted is as it was to be', () => {
  expect(afterUndo(emptyOverlay(), creationOf('a'), [deletion]).left).toEqual({ changes: [], isWhole: true })
})

test('a new group in which another device put a channel stays with that one, and loses those of the gesture', () => {
  for (const names of [['a'], ['a', 'b']]) {
    const { left, state } = afterUndo(emptyOverlay(), creationOf(...names), [isIn(evening, 'c', true)])
    expect([left!.isWhole, valueOf(state, evening, 'name'), holds(state, evening)]).toEqual([false, 'Evening', ['c']])
  }
  // One of the gesture, taken out then put back, is theirs from then on.
  const { state } = afterUndo(emptyOverlay(), creationOf('a', 'b'), [isIn(evening, 'b', false), isIn(evening, 'b', true)])
  expect([valueOf(state, evening, 'name'), holds(state, evening)]).toEqual(['Evening', ['b']])
  // And when all of them are, or when it was made empty, there is nothing left to take back.
  expect(afterUndo(emptyOverlay(), creationOf('a'), [isIn(evening, 'a', false), isIn(evening, 'a', true)]).left).toBeNull()
  const filled = afterUndo(emptyOverlay(), creationOf(), [isIn(evening, 'c', true)])
  expect([filled.left, valueOf(filled.state, evening, 'name'), holds(filled.state, evening)]).toEqual([null, 'Evening', ['c']])
})

test('a channel that both put in the new group at the same time stays there', () => {
  const { changes, undo } = creationOf('a', 'b')
  const made = make(emptyOverlay(), changes)
  const now = made.mergedWith([], [new SetAddition(evening, 'b', clock('phone'), null)])
  const left = undoOf(undo, made)(now)!
  expect(left).toEqual({ changes: [isIn(evening, 'a', false)], isWhole: false })
  expect(holds(make(now, left.changes), evening)).toEqual(['b'])
})

test('a new playlist is taken back as a new group is', () => {
  const night = 'playlist/viewer/made'
  const creation = { changes: [field(night, 'name', 'Night'), isIn(night, 'a', true)], undo: [field(night, 'name', null)] }
  expect(afterUndo(emptyOverlay(), creation).left).toEqual({ changes: creation.undo, isWhole: true })
  expect(afterUndo(emptyOverlay(), creation, [field(night, 'a', 'M')]).left).toEqual({ changes: creation.undo, isWhole: false })
  const { state } = afterUndo(emptyOverlay(), creation, [isIn(night, 'c', true)])
  expect([valueOf(state, night, 'name'), holds(state, night)]).toEqual(['Night', ['c']])
})
