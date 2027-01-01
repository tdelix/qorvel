import { expect, test } from 'vitest'
import { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { actionsOf, blockOf, isWhole, kept, startedFrom, tickedAll, ticksIn, toggled, untickedAll, type Selection } from './selection.ts'

const channel = (name: string) => new ShownChannel(`channel/main/${name}`, 'main', name, name, 1, null, null, [name], null, null, null)
const id = (name: string) => `channel/main/${name}`
const group = (grouping: string | null, id: string, ...names: string[]) => new ShownGroup(grouping, id, null, names.map(channel))
const favourites = group(null, 'favorites', 'a', 'd', 'f')
const [evening, morning] = [group(null, 'personal_group/me/evening', 'b', 'a', 'e'), group(null, 'personal_group/me/morning')]
const [belgium, france, nowhere] = [group('country', 'country/BE', 'a', 'b', 'c'), group('country', 'country/FR', 'd', 'e'), group('country', 'country/', 'f')]
const byCountry = [favourites, evening, morning, belgium, france, nowhere]
const [sportHere, newsHere, sportThere] = [
  group('country_theme', 'country_theme/BE/sport', 'a'),
  group('country_theme', 'country_theme/BE/news', 'b', 'c'),
  group('country_theme', 'country_theme/FR/sport', 'd', 'e'),
]
const byBoth = [favourites, evening, morning, sportHere, newsHere, sportThere]

/** The names, each with the group it is ticked in; a group alone is ticked itself. */
const ticked = (...items: [ShownGroup, string?][]): Selection =>
  items.map(([group, name]) => ({ group, ...(name && { channel: channel(name) }) })).reduce<Selection | null>((all, of) => (all ? toggled(all, of) : startedFrom(of)), null)!
const offered = (selection: Selection, groups = byCountry) => actionsOf(selection, groups).join(' ')

test('one is ticked where it begins, others are added, and one is unticked as it was ticked', () => {
  const two = ticked([belgium, 'a'], [france, 'e'])
  expect(ticksIn(two, byCountry)).toEqual({ channels: [id('a'), id('e')], groups: [] })
  const one = toggled(two, { group: favourites, channel: channel('a') })
  expect(ticksIn(one, byCountry)).toEqual({ channels: [id('e')], groups: [] })
  expect(ticksIn(toggled(one, { group: belgium }), byCountry)).toEqual({ channels: [id('e')], groups: ['country/BE'] })
  // The one it began with is not changed.
  expect(ticksIn(two, byCountry).channels).toHaveLength(2)
})

test('they are said in the order of the list, or of the group that has them all', () => {
  expect(ticksIn(ticked([nowhere], [france, 'e'], [belgium, 'c'], [belgium, 'a'], [belgium]), byCountry)).toEqual({
    channels: [id('a'), id('c'), id('e')],
    groups: ['country/BE', 'country/'],
  })
  expect(ticksIn(ticked([belgium, 'a'], [belgium, 'b'], [evening, 'e']), byCountry).channels).toEqual(['b', 'a', 'e'].map(id))
  // Some are in groups of the user alone: their country is hidden.
  expect(ticksIn(ticked([evening, 'b'], [belgium, 'c'], [france, 'd']), [evening, france, belgium]).channels).toEqual(['d', 'b', 'c'].map(id))
  expect(ticksIn(ticked([evening, 'b'], [france, 'd']), [evening, france]).channels).toEqual(['d', 'b'].map(id))
})

test('all the channels of a group are ticked at once, and all is unticked at once', () => {
  const some = ticked([france, 'd'], [belgium, 'b'])
  expect(isWhole(some, belgium)).toBe(false)
  const all = tickedAll(some, belgium)
  expect(isWhole(all, belgium)).toBe(true)
  expect(ticksIn(all, byCountry).channels).toEqual(['a', 'b', 'c', 'd'].map(id))
  // They are, rather than the group that it may have begun with.
  expect(ticksIn(tickedAll(ticked([belgium]), belgium), byCountry)).toEqual({ channels: ['a', 'b', 'c'].map(id), groups: [] })
  expect(isWhole(all, morning)).toBe(true)
  expect(ticksIn(untickedAll(all), byCountry)).toEqual({ channels: [], groups: [] })
})

test('what left the list is not ticked any more, even once it is back', () => {
  const all = ticked([belgium, 'a'], [france, 'e'], [belgium], [nowhere])
  const without = [group(null, 'favorites', 'd'), evening, group('country', 'country/BE', 'b', 'c'), france]
  const left = kept(all, without)
  // It is still in a group of the user.
  expect(ticksIn(left, without)).toEqual({ channels: [id('e'), id('a')], groups: ['country/BE'] })
  expect(ticksIn(kept(left, [france]), byCountry)).toEqual({ channels: [id('e')], groups: [] })
  // As long as nothing left it, it is the same.
  expect(kept(all, byCountry)).toBe(all)
})

test('channels alone have each action that holds for all of them', () => {
  expect(offered(ticked([belgium, 'b'], [belgium, 'c']))).toBe('hide toTop addToGroup move addFavourites')
  expect(offered(ticked([belgium, 'a'], [belgium, 'b']))).toBe('hide toTop addToGroup move addFavourites')
  expect(offered(ticked([belgium, 'a'], [france, 'd']))).toBe('hide addToGroup removeFavourites')
  expect(offered(ticked([evening, 'b'], [evening, 'a']))).toBe('hide toTop addToGroup move removeFromGroup addFavourites')
  expect(offered(ticked([favourites, 'a'], [favourites, 'd']))).toBe('hide toTop addToGroup move removeFavourites')
})

test('a move, and leaving a group, are of the group where the last one was ticked', () => {
  // Both are in the group of the user, but one was ticked out of it since.
  expect(offered(ticked([evening, 'b'], [belgium, 'c']))).toBe('hide toTop addToGroup move addFavourites')
  expect(offered(ticked([evening, 'b'], [france, 'e']))).toBe('hide addToGroup addFavourites')
  expect(offered(ticked([belgium, 'c'], [evening, 'b']))).toBe('hide addToGroup addFavourites')
})

test('there is no moving all of a group, which has nowhere to go', () => {
  expect(offered(tickedAll(ticked([belgium, 'a']), belgium))).toBe('hide addToGroup addFavourites')
  expect(offered(ticked([nowhere, 'f']))).toBe('hide addToGroup removeFavourites')
})

test('groups alone are hidden, and moved when they are of one kind and of one country', () => {
  expect(offered(ticked([belgium], [france]))).toBe('hide move')
  expect(offered(ticked([sportHere], [newsHere]), byBoth)).toBe('hide')
  expect(offered(ticked([sportHere]), byBoth)).toBe('hide move')
  expect(offered(ticked([sportHere], [sportThere]), byBoth)).toBe('hide')
})

test('groups of the user are moved alone, and nothing is done to them with anything else', () => {
  expect(offered(ticked([evening]))).toBe('move')
  expect(offered(ticked([evening], [morning]))).toBe('')
  expect(offered(ticked([evening], [belgium]))).toBe('')
  expect(offered(ticked([evening], [belgium, 'c']))).toBe('')
})

test('channels and groups together are only hidden, and nothing ticked has nothing to be done', () => {
  expect(offered(ticked([belgium], [france, 'e']))).toBe('hide')
  expect(offered(untickedAll(ticked([belgium])))).toBe('')
})

test('a handle takes along those ticked with its line, when they can all be moved there', () => {
  const block = (selection: Selection, group: ShownGroup, name: string) => [...blockOf(selection, byCountry, { group, channel: channel(name) })].sort()
  const two = ticked([belgium, 'a'], [belgium, 'c'])
  expect(block(two, belgium, 'c')).toEqual([id('a'), id('c')])
  // One that is not ticked goes alone, and so does one whose others are elsewhere.
  expect(block(two, belgium, 'b')).toEqual([id('b')])
  expect(block(ticked([belgium, 'a'], [france, 'e']), belgium, 'a')).toEqual([id('a')])
  expect(block(ticked([belgium, 'a'], [france]), belgium, 'a')).toEqual([id('a')])
  // They are seen in another group than the one where they were ticked.
  expect(block(ticked([belgium, 'b'], [belgium, 'a']), evening, 'b')).toEqual([id('a'), id('b')])
})
