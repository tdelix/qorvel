import { expect, test } from 'vitest'
import { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { besideOf, endOf, hiddenAs, inOrder, isWhole, kept, missingIn, none, ownGroups, placesOf, range, stillWhole, toggled } from './selection.ts'

const channel = (name: string) => new ShownChannel(`channel/main/${name}`, 'main', name, name, 1, null, null, [name], null, null, null)
const ids = (names: string) => [...names].map((name) => `channel/main/${name}`)
const group = (grouping: string | null, id: string, names = '') => new ShownGroup(grouping, id, null, [...names].map(channel))
const favourites = group(null, 'favorites', 'adf')
const [evening, morning] = [group(null, 'personal_group/me/evening', 'bae'), group(null, 'personal_group/me/morning')]
const [belgium, france, nowhere] = [group('country', 'country/BE', 'abc'), group('country', 'country/FR', 'de'), group('country', 'country/', 'f')]
const all = [favourites, evening, morning, belgium, france, nowhere]
const ticked = (names: string) => new Set(ids(names))

test('several are ticked at once, and unticked at once when all of them were', () => {
  const some = toggled(none, ids('ab'))
  expect(some).toEqual(ticked('ab'))
  expect(toggled(some, ids('bc'))).toEqual(ticked('abc'))
  expect(toggled(some, ids('ab'))).toEqual(none)
  // The one it began with is not changed.
  expect([some.size, none.size]).toEqual([2, 0])
})

test('a group is hidden as one as long as nothing of it was unticked', () => {
  const wholes = new Set(['country/BE', 'country/FR'])
  expect(stillWhole(wholes, ids('f'), all)).toBe(wholes)
  const left = stillWhole(wholes, ids('df'), all)
  expect([...left]).toEqual(['country/BE'])
  expect(hiddenAs(ids('abcef'), left, all)).toEqual({ groups: ['country/BE'], many: ids('ef') })
  expect(hiddenAs(ids('ab'), left, [france])).toEqual({ groups: [], many: ids('ab') })
})

test('what left the list is not ticked any more, even once it is back', () => {
  const its = ticked('aef')
  const without = [group(null, 'favorites', 'd'), evening, france]
  const left = kept(its, without)
  // One is still in a group of the user.
  expect(left).toEqual(ticked('ae'))
  expect(kept(left, all)).toBe(left)
  expect(kept(its, all)).toBe(its)
})

test('what does not show stays ticked as long as it is hidden', () => {
  const off = new Map([[ids('f')[0]!, { channels: ids('f'), by: [] }]])
  const its = ticked('af')
  expect(kept(its, [belgium], off)).toBe(its)
  expect(kept(its, [france], off)).toEqual(ticked('f'))
})

test('all that is between two that are seen is taken with them, whichever comes first', () => {
  expect(range(ids('abcde'), ids('b')[0]!, ids('d')[0]!)).toEqual(ids('bcd'))
  expect(range(ids('abcde'), ids('d')[0]!, ids('b')[0]!)).toEqual(ids('bcd'))
  // One of the two is not looked at any more.
  expect(range(ids('abc'), ids('d')[0]!, ids('b')[0]!)).toEqual([])
})

test('several go just before a channel of their group or just after it, those that move being no place', () => {
  const its = group(null, 'favorites', 'abcdef')
  const beside = (moved: string, end: 'before' | 'after', at: string) => besideOf(its, ids(moved), end, ids(at)[0]!)
  const between = (after: string | null, before: string | null) => ({ after: after && ids(after)[0], before: before && ids(before)[0] })
  expect(beside('ce', 'before', 'b')).toEqual(between('a', 'b'))
  expect(beside('ce', 'after', 'b')).toEqual(between('b', 'd'))
  expect(beside('ce', 'before', 'a')).toEqual(between(null, 'a'))
  expect(beside('ce', 'after', 'f')).toEqual(between('f', null))
  // It left the group meanwhile.
  expect(beside('ce', 'after', 'z')).toBeNull()
})

test('they are said in the order of the group that is open when it has them all, or else in that of the list', () => {
  expect(inOrder(ticked('eab'), all, evening)).toEqual(ids('bae'))
  expect(inOrder(ticked('ead'), all, evening)).toEqual(ids('ade'))
  expect(inOrder(ticked('fdca'), all, null)).toEqual(ids('acdf'))
  // Some are in groups of the user alone: their country is hidden.
  expect(inOrder(ticked('bd'), [evening, france], null)).toEqual(ids('db'))
})

test('a move is made in the group that is open when it has them all, or else in the one the list makes for each', () => {
  const said = (names: string, here: ShownGroup | null, groups = all) => placesOf(ids(names), groups, here).map(({ group, channels }) => [group.id, channels.map((id) => id.at(-1)).join('')])
  expect(said('ab', evening)).toEqual([[evening.id, 'ab']])
  expect(said('ab', null)).toEqual([[belgium.id, 'ab']])
  expect(said('ad', belgium)).toEqual([[belgium.id, 'a'], [france.id, 'd']])
  expect(said('ae', null, [evening, france])).toEqual([[france.id, 'e'], [evening.id, 'a']])
})

test('they go between the end that is asked for and the first of the others there', () => {
  expect(endOf({ group: belgium, channels: ids('a') }, 'first')).toEqual({ after: null, before: ids('b')[0] })
  expect(endOf({ group: belgium, channels: ids('ac') }, 'last')).toEqual({ after: ids('b')[0], before: null })
  expect([isWhole({ group: france, channels: ids('ed') }), isWhole({ group: belgium, channels: ids('ab') })]).toEqual([true, false])
})

test('they are offered the groups of the user that lack one of them', () => {
  expect(ownGroups(all, ids('ab'))).toEqual([morning])
  expect(ownGroups(all, ids('ac'))).toEqual([evening, morning])
  expect(missingIn(evening, ids('ac'))).toEqual(ids('c'))
  expect(missingIn(undefined, ids('ac'))).toEqual(ids('ac'))
})
