import { expect, test } from 'vitest'
import { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { idsOf, isAsItWas, movedBy, movedTo, neighboursOf, placeOf, together, type Moving } from './move.ts'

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
  const start: Moving = { groups, group: 'personal_group/me/one', items: new Set(['channel/main/a']) }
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
  const own: Moving = { groups, group: null, items: new Set(['personal_group/me/two']) }
  expect(movedBy(own, 1)).toBe(own)
  const first = movedBy(own, -1)
  expect(ids(first)).toEqual(['favorites', 'personal_group/me/two', 'personal_group/me/one', 'country/BE', 'country/FR'])
  expect(movedBy(first, -1)).toBe(first)
  expect(neighboursOf(first)).toEqual({ after: null, before: 'personal_group/me/one' })

  const country: Moving = { groups, group: null, items: new Set(['country/FR']) }
  expect(placeOf(country)).toEqual({ place: 2, of: 2 })
  expect(neighboursOf(movedBy(country, -1))).toEqual({ after: null, before: 'country/BE' })
  expect(movedBy(movedBy(country, -1), -1).groups.map(({ id }) => id)).toEqual(['favorites', 'personal_group/me/one', 'personal_group/me/two', 'country/FR', 'country/BE'])
})

test('a channel is put at any place of its group', () => {
  const start: Moving = { groups, group: 'personal_group/me/one', items: new Set(['channel/main/a']) }
  const order = (place: number) => movedTo(start, place).groups[1]!.channels.map(({ key }) => key).join('')
  expect([0, 1, 2].map(order)).toEqual(['abc', 'bac', 'bca'])
  expect(neighboursOf(movedTo(start, 1))).toEqual({ after: 'channel/main/b', before: 'channel/main/c' })
  expect(movedTo(start, 2).groups[3]).toBe(groups[3])
})

test('several go together, as one, and those they pass keep their order', () => {
  const many = new ShownGroup('country', 'country/NL', null, ['a', 'b', 'c', 'd', 'e'].map(channel))
  const start: Moving = { groups: [groups[0]!, many], group: 'country/NL', items: new Set(['channel/main/d', 'channel/main/b']) }
  const order = (moving: Moving) => moving.groups[1]!.channels.map(({ key }) => key).join('')
  const block = together(start)
  expect(order(block)).toBe('abdce')
  expect(idsOf(block)).toEqual(['channel/main/b', 'channel/main/d'])
  // Among the three others, there are four places.
  expect(placeOf(block)).toEqual({ place: 2, of: 4 })
  expect(neighboursOf(block)).toEqual({ after: 'channel/main/a', before: 'channel/main/c' })
  expect([0, 1, 2, 3].map((place) => order(movedTo(start, place)))).toEqual(['bdace', 'abdce', 'acbde', 'acebd'])
  const last = movedBy(movedBy(block, 1), 1)
  expect(order(last)).toBe('acebd')
  expect(movedBy(last, 1)).toBe(last)
  expect(neighboursOf(last)).toEqual({ after: 'channel/main/e', before: null })
  expect(isAsItWas(start, block)).toBe(false)
  expect(isAsItWas(block, movedBy(movedBy(block, 1), -1))).toBe(true)
  // Those that are next to each other already stay as they are.
  const beside: Moving = { ...start, items: new Set(['channel/main/b', 'channel/main/c']) }
  expect(together(beside)).toBe(beside)
})

test('several groups go together among those of their kind', () => {
  const of = (...codes: string[]) => codes.map((code) => new ShownGroup('country', `country/${code}`, null, []))
  const start: Moving = { groups: [...groups.slice(0, 3), ...of('BE', 'FR', 'NL', 'DE')], group: null, items: new Set(['country/BE', 'country/NL']) }
  expect(ids(together(start)).slice(3)).toEqual(['country/BE', 'country/NL', 'country/FR', 'country/DE'])
  const last = movedTo(start, 2)
  expect(ids(last)).toEqual(['favorites', 'personal_group/me/one', 'personal_group/me/two', 'country/FR', 'country/DE', 'country/BE', 'country/NL'])
  expect(neighboursOf(last)).toEqual({ after: 'country/DE', before: null })
})
