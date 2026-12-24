import { expect, test } from 'vitest'
import { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { movedBy, movedTo, neighboursOf, placeOf, type Moving } from './move.ts'

const channel = (name: string) => new ShownChannel(`channel/main/${name}`, 'main', name, name, 1, null, null, [name], null, null, null)
const groups = [
  new ShownGroup(null, 'favorites', null, [channel('a')]),
  new ShownGroup(null, 'personal_group/me/one', 'One', [channel('a'), channel('b'), channel('c')]),
  new ShownGroup(null, 'personal_group/me/two', 'Two', []),
  new ShownGroup('country', 'country/BE', null, [channel('a')]),
  new ShownGroup('country', 'country/FR', null, [channel('b')]),
]
const ids = ({ groups }: Moving) => groups.map(({ id }) => id)

test('a channel goes up and down its own group, and stops at both ends', () => {
  const start: Moving = { groups, group: 'personal_group/me/one', channel: 'channel/main/a' }
  expect(movedBy(start, -1)).toBe(start)
  expect(neighboursOf(start)).toEqual({ after: null, before: 'channel/main/b' })
  const once = movedBy(start, 1)
  expect(placeOf(once)).toEqual({ place: 2, of: 3 })
  expect(neighboursOf(once)).toEqual({ after: 'channel/main/b', before: 'channel/main/c' })
  const last = movedBy(once, 1)
  expect(movedBy(last, 1)).toBe(last)
  expect(neighboursOf(last)).toEqual({ after: 'channel/main/c', before: null })
  // The other groups that have it, and the list it began from, are as they were.
  expect(last.groups[0]).toBe(groups[0])
  expect(groups[1]!.channels.map(({ key }) => key)).toEqual(['a', 'b', 'c'])
})

test('a group goes among those of its kind alone', () => {
  const own: Moving = { groups, group: 'personal_group/me/two', channel: null }
  expect(movedBy(own, 1)).toBe(own)
  const first = movedBy(own, -1)
  expect(ids(first)).toEqual(['favorites', 'personal_group/me/two', 'personal_group/me/one', 'country/BE', 'country/FR'])
  expect(movedBy(first, -1)).toBe(first)
  expect(neighboursOf(first)).toEqual({ after: null, before: 'personal_group/me/one' })

  const country: Moving = { groups, group: 'country/FR', channel: null }
  expect(placeOf(country)).toEqual({ place: 2, of: 2 })
  expect(neighboursOf(movedBy(country, -1))).toEqual({ after: null, before: 'country/BE' })
  expect(movedBy(movedBy(country, -1), -1).groups.map(({ id }) => id)).toEqual(['favorites', 'personal_group/me/one', 'personal_group/me/two', 'country/FR', 'country/BE'])
})

test('a channel is put at any place of its group', () => {
  const start: Moving = { groups, group: 'personal_group/me/one', channel: 'channel/main/a' }
  const order = (place: number) => movedTo(start, place).groups[1]!.channels.map(({ key }) => key).join('')
  expect([0, 1, 2].map(order)).toEqual(['abc', 'bac', 'bca'])
  expect(neighboursOf(movedTo(start, 1))).toEqual({ after: 'channel/main/b', before: 'channel/main/c' })
  expect(movedTo(start, 2).groups[3]).toBe(groups[3])
})
