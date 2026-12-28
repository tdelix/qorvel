import { expect, test } from 'vitest'
import type { ShownChannel, ShownGroup } from '../shared/shared.mjs'
import { entriesOf, isOfChild, type Entry, type MenuOf } from './item-menu.ts'
import type { Ranking } from './effective-list.ts'
import { emptyOverlay, FieldWrite } from '../shared/shared.mjs'

const channel = (key: string, country: string | null, theme: string): ShownChannel => ({
  id: `channel/main/${key}`, source: 'main', key, name: key, number: 1, country, theme, qualities: [], quality: null, mark: null, logo: null,
})
const [one, two, unknown] = [channel('one', 'BE', 'sport'), channel('two', 'FR', 'news'), channel('unknown', null, 'other')]
const group = (id: string, grouping: string | null, channels: ShownChannel[], name: string | null = null): ShownGroup => ({ id, grouping, name, channels })
const favourites = group('favorites', null, [one])
const [evening, empty] = [group('personal_group/mine', null, [two], 'Evening'), group('personal_group/empty', null, [], 'Empty')]
const own = [favourites, evening, empty]
const belgium = group('country/BE', 'country', [one])
const nowhere = group('country/', 'country', [unknown])
const sport = group('theme/sport', 'theme', [one])
const both = group('country_theme/BE/sport', 'country_theme', [one])

/** Each entry as text: what it does, then what it is about when that is not the item itself. */
const said = (entries: Entry[]) => entries.map((entry) => ('group' in entry ? `${entry.does} ${entry.group.id}` : 'item' in entry ? `${entry.does} ${entry.item}` : entry.does))
const offered = (menu: MenuOf, ranking: Ranking = 'country', { hidden = [], isChild = false }: { hidden?: string[]; isChild?: boolean } = {}) =>
  said(entriesOf(menu, { groups: [...own, belgium, nowhere], ranking, hidden: new Set(hidden), isChild }))

test('a channel has the entries of the TV, in their order', () => {
  expect(offered({ group: belgium, channel: one })).toEqual([
    'removeFavourite', 'toPlaylist', 'addToGroup personal_group/mine', 'addToGroup personal_group/empty', 'newGroup', 'rename', 'move', 'hideChannel', 'hide country/BE', 'hide theme/sport', 'select',
  ])
  expect(offered({ group: belgium, channel: two })[0]).toBe('addFavourite')
  expect(offered({ group: belgium, channel: two })).not.toContain('addToGroup personal_group/mine')
})

test('what a channel is hidden with follows the ranking and the group it is seen in', () => {
  const hides = (menu: MenuOf, ranking: Ranking, hidden: string[] = []) => offered(menu, ranking, { hidden }).filter((entry) => entry.startsWith('hide '))
  expect(hides({ group: belgium, channel: one }, 'country')).toEqual(['hide country/BE', 'hide theme/sport'])
  expect(hides({ group: sport, channel: one }, 'theme')).toEqual(['hide theme/sport', 'hide country/BE'])
  expect(hides({ group: both, channel: one }, 'country_theme')).toEqual(['hide country_theme/BE/sport', 'hide country/BE', 'hide theme/sport'])
  // Among the favourites and in a group of the user, the group is theirs: it is not hidden from there.
  expect(hides({ group: favourites, channel: one }, 'country')).toEqual(['hide theme/sport'])
  expect(hides({ group: evening, channel: two }, 'country_theme')).toEqual(['hide country/FR', 'hide theme/news'])
  expect(hides({ group: evening, channel: two }, 'country_theme', ['country/FR', 'theme/news'])).toEqual([])
  expect(hides({ group: nowhere, channel: unknown }, 'country', ['theme/other'])).toEqual(['hide country/'])
})

test('a channel is taken out of a group of the user from there alone', () => {
  expect(offered({ group: evening, channel: two })).toEqual(['addFavourite', 'toPlaylist', 'addToGroup personal_group/empty', 'removeFromGroup', 'newGroup', 'rename', 'move', 'hideChannel', 'hide theme/news', 'select'])
  expect(offered({ group: belgium, channel: two })).not.toContain('removeFromGroup')
})

test('a group has the entries of the TV: one of the user is deleted, another is hidden, the favourites are neither', () => {
  expect(offered({ group: belgium })).toEqual(['move', 'hide country/BE', 'newGroup', 'newPlaylist', 'select'])
  expect(offered({ group: both }, 'country_theme')).toEqual(['move', 'hide country_theme/BE/sport', 'newGroup', 'newPlaylist', 'select'])
  expect(offered({ group: evening })).toEqual(['rename', 'move', 'deleteGroup', 'newGroup', 'newPlaylist', 'select'])
  expect(offered({ group: empty })).toEqual(['rename', 'move', 'deleteGroup', 'newGroup', 'newPlaylist', 'select'])
  expect(offered({ group: favourites })).toEqual(['newGroup', 'newPlaylist'])
})

test('from the profile of a child, no playlist is changed, nor the name of a channel, that of the whole household', () => {
  expect(offered({ group: belgium, channel: one }, 'country', { isChild: true })).not.toContain('toPlaylist')
  expect(offered({ group: belgium, channel: one }, 'country', { isChild: true })).not.toContain('rename')
  expect(offered({ group: evening }, 'country', { isChild: true })).toEqual(['rename', 'move', 'deleteGroup', 'newGroup', 'select'])
  const profile = (id: string, value: number) => new FieldWrite(`profile/${id}`, 'is_child', value, '000000000000001:0000000000:tv')
  const overlay = emptyOverlay().mergedWith([profile('kid', 1), profile('grown', 0)], [])
  expect(['kid', 'grown', 'gone'].map((id) => isOfChild(overlay, id))).toEqual([true, false, false])
})
