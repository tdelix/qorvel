// @vitest-environment happy-dom
import { beforeAll, expect, test } from 'vitest'
import { gestureOf } from './gesture.ts'
import { written } from '../changes.ts'
import { openLanguage } from '../language.ts'
import { emptyOverlay, FieldWrite, SetAddition, Source, SourceChannel, SourceGroup, type Overlay } from '../shared/shared.mjs'
import { effectiveList } from './effective-list.ts'
import { aloneOf, hasAdults, wholeList, type WholeList } from './whole.ts'

beforeAll(() => openLanguage())

let clocks = 1
const clock = () => `${++clocks}`.padStart(15, '0') + ':0000000000:tv'
type Its = { country?: string; theme?: string; line?: string; quality?: string; rank?: number; adult?: boolean }
const channel = (key: string, order: number, { country = 'BE', theme = 'news', line, quality, rank = 6, adult = false }: Its = {}) =>
  new SourceChannel(key, order, `Fictive ${key}`, null, country, null, country, theme || null, adult, null, line ?? null, rank, quality ?? null)
const delivered = [
  new Source('s', 1, [new SourceGroup('BE', 'Belgium', 0, false), new SourceGroup('FR', 'France', 1, false)], [
    channel('1', 0),
    channel('2', 1),
    channel('3', 2, { theme: 'sport' }),
    channel('hd', 3, { line: 'x', quality: 'HD', rank: 4 }),
    channel('4k', 4, { line: 'x', quality: '4K', rank: 1 }),
    channel('5', 5, { country: 'FR' }),
    channel('6', 6, { country: 'FR' }),
    channel('7', 7, { country: 'FR', theme: 'sport' }),
    channel('8', 8, { country: 'FR', theme: '' }),
    channel('9', 9, { country: 'FR', adult: true }),
  ]),
]
const house = (hidden: string[], favourites: string[] = [], playlist: string[] = []): Overlay =>
  emptyOverlay().mergedWith(
    [new FieldWrite('profile/me', 'name', 'Me', clock()), new FieldWrite('profile/me', 'is_child', 0, clock()), new FieldWrite('profile/me', 'created_at', 1, clock()), new FieldWrite('source/s', 'name', 'House', clock()), new FieldWrite('playlist/me/p', 'name', 'Evening', clock())],
    [
      ...hidden.map((item) => new SetAddition(item.startsWith('movie') ? 'hidden_categories/me' : 'hidden/me', item, clock(), null)),
      ...favourites.map((item) => new SetAddition('favorites/me', item, clock(), null)),
      ...playlist.map((item) => new SetAddition('playlist/me/p', item, clock(), null)),
    ],
  )
const listOf = (overlay: Overlay) => effectiveList(overlay, 'me', { sources: [], delivered })
const wholeOf = (overlay: Overlay, isChild = false) => wholeList(overlay, 'me', { delivered }, listOf(overlay), isChild)
const c = (...keys: string[]) => keys.map((key) => `channel/s/${key}`)
const told = (groups: ReturnType<WholeList['groupsBy']>) => Object.fromEntries(groups.map(({ id, channels }) => [id, channels.map(({ key }) => key)]))
const shownIn = (overlay: Overlay) => listOf(overlay).groupsBy('country').filter(({ id }) => id.startsWith('country/')).flatMap(({ channels }) => channels.map(({ key }) => key))

test('what is hidden is where it would be, and says why', () => {
  expect(wholeOf(house([]))).toBeNull()
  const whole = wholeOf(house(['country/FR', ...c('2'), 'theme/sport', ...c('5')]))!
  expect(told(whole.groupsBy('country'))).toEqual({ 'country/BE': ['1', '2', '3', '4k'], 'country/FR': ['5', '6', '7', '8'] })
  expect(told(whole.hiddenBy('country'))).toEqual({ 'country/BE': ['2', '3'], 'country/FR': ['5', '6', '7', '8'] })
  expect(told(whole.hiddenBy('theme'))).toMatchObject({ 'theme/sport': ['3', '7'] })
  expect(whole.off.get('channel/s/2')).toEqual({ channels: c('2'), by: [] })
  expect(whole.off.get('channel/s/5')).toEqual({ channels: c('5'), by: ['country/FR'] })
  expect(whole.off.get('channel/s/7')!.by.sort()).toEqual(['country/FR', 'theme/sport'])
  expect(whole.off.has('channel/s/1')).toBe(false)
  expect(whole.count).toBe(6)
})

test('the last thing that was hidden comes first, with the time of it', () => {
  const overlay = house(['country/FR', ...c('2'), ...c('gone'), 'movie_category/s/m'])
  const { byDate, count } = wholeOf(overlay)!
  expect(byDate.map(({ line: { id } }) => id)).toEqual(['movie_category/s/m', 'channel/s/gone', 'channel/s/2', 'country/FR'])
  expect(byDate.map(({ channel }) => channel?.key ?? null)).toEqual([null, null, '2', null])
  expect(byDate.map(({ at }) => at)).toEqual([...byDate.map(({ at }) => at!)].sort((one, other) => other - one))
  // The four channels of France, the one that is alone, the one that is gone and the films.
  expect(count).toBe(7)
})

test('one quality of a channel that shows is hidden apart', () => {
  const whole = wholeOf(house(c('4k')))!
  expect(told(whole.groupsBy('country'))).toMatchObject({ 'country/BE': ['1', '2', '3', 'hd', '4k'] })
  expect(told(whole.hiddenBy('country'))).toEqual({ 'country/BE': ['4k'] })
  expect(whole.off.get('channel/s/4k')).toEqual({ channels: c('4k'), by: [] })
  // Both of them are one line.
  expect(wholeOf(house(c('4k', 'hd')))!.off.get('channel/s/4k')).toEqual({ channels: c('4k', 'hd'), by: [] })
})

test('a child is not told what a group takes away from it', () => {
  const whole = wholeOf(house(['country/FR', ...c('2')]), true)!
  expect(told(whole.groupsBy('country'))).toEqual({ 'country/BE': ['1', '2', '3', '4k'] })
  expect(whole.count).toBe(1)
})

test('one that a group hides shows all the same among the favourites, for a child as well', () => {
  for (const isChild of [false, true]) {
    const whole = wholeOf(house(['country/FR', ...c('2')], c('5', '2')), isChild)!
    expect(told(whole.groupsBy('country'))).toMatchObject({ favorites: ['5', '2'] })
    expect(['5', '2', '7'].map((key) => whole.isOffIn('favorites', c(key)[0]!))).toEqual([false, true, !isChild])
    expect(whole.isOffIn(null, 'channel/s/5')).toBe(false)
    expect(whole.isOffIn('country/FR', 'channel/s/5')).toBe(!isChild)
  }
})

test('a child is not told either the name of one that was hidden by itself, a group hiding it since', () => {
  const overlay = house([...c('5', '2'), 'country/FR'])
  expect(wholeOf(overlay)!.byDate.map(({ line: { id } }) => id)).toEqual(['country/FR', 'channel/s/2', 'channel/s/5'])
  const whole = wholeOf(overlay, true)!
  expect(whole.byDate.map(({ line: { id } }) => id)).toEqual(['country/FR', 'channel/s/2'])
  expect(whole.count).toBe(1)
})

/** What shows once `keys` alone are shown again, and what comes there later. */
const alone = (overlay: Overlay, keys: string[], groups: string[] = []) => {
  const asked = { does: 'showAlone' as const, many: c(...keys), groups, title: null, profile: 'me' }
  const { fields, entries } = written(gestureOf(asked, { overlay, delivered, gestures: overlay.gestures('me', delivered) })!.changes, clock, overlay)
  return overlay.mergedWith(fields, entries)
}
test('one channel alone comes back from a country that is hidden, the rest of it staying so', () => {
  const before = house(['country/FR'])
  const after = alone(before, ['5'])
  expect(shownIn(after)).toEqual(['1', '2', '3', '4k', '5'])
  // By their themes when it can be, for those that will come there.
  // The adult one as well, which nobody is told of.
  expect(after.elementsOf('hidden/me').sort()).toEqual(['channel/s/6', 'channel/s/9', 'country_theme/FR/other', 'country_theme/FR/sport'])
  expect(wholeOf(after)!.byDate.map(({ line: { id } }) => id)).not.toContain('channel/s/9')
  expect(shownIn(alone(before, ['5', '7']))).toEqual(['1', '2', '3', '4k', '5', '7'])
})

test('one that several things hide comes back alone as well, and the qualities of a line together', () => {
  expect(shownIn(alone(house(['country/FR', 'theme/sport', ...c('7')]), ['7']))).toEqual(['1', '2', '4k', '7'])
  expect(shownIn(alone(house(['group/s/BE']), ['4k']))).toEqual(['4k', '5', '6', '7', '8'])
  expect(shownIn(alone(house(['group/s/BE']), ['1']))).toEqual(['1', '5', '6', '7', '8'])
})

test('a group that is asked for whole comes back with all that it has, and what else hides some of it is what it was', () => {
  expect(alone(house(['country/FR']), ['5', '6', '7', '8'], ['country/FR']).elementsOf('hidden/me')).toEqual([])
  // It is not hidden itself: what is asked for is what does not show in it.
  expect(alone(house(['theme/sport']), ['7'], ['country/FR']).elementsOf('hidden/me')).toEqual(['country_theme/BE/sport'])
})

test('what is not hidden any more has nothing to come back from', () => {
  expect(aloneOf(house([]), 'me', delivered, c('5'))).toBeNull()
})

test('one that is among the favourites or in a playlist does not leave them for another to come back alone', () => {
  const after = alone(house(['country/FR'], c('6')), ['5'])
  expect(listOf(after).groupsBy('country')[0]!.channels.map(({ key }) => key)).toEqual(['6'])
  expect(shownIn(after)).toEqual(['1', '2', '3', '4k', '5', '6'])
  const { playlists } = listOf(alone(house(['country/FR'], [], c('6')), ['5']))
  expect(playlists[0]!.channels.map(({ missing, name }) => [missing, name])).toEqual([[false, 'Fictive 6']])
})

test('what hides several channels tells whether some are for adults, by themselves or by their group', () => {
  const has = (...items: string[]) => hasAdults(delivered, items)
  expect([has('country/FR'), has('theme/news'), has('country_theme/FR/news'), has('group/s/FR')]).toEqual([true, true, true, true])
  expect([has(), has('country/BE'), has('theme/sport'), has('country_theme/FR/sport'), has('group/t/FR')]).toEqual([false, false, false, false, false])
  const ofGroup = [new Source('t', 2, [new SourceGroup('x', 'X', 0, true), new SourceGroup('y', 'Y', 1, false)], [new SourceChannel('1', 0, 'Fictive', null, 'x', null, null, null, false, null, null, 6, null)])]
  expect([hasAdults(ofGroup, ['country/']), hasAdults(ofGroup, ['theme/']), hasAdults(ofGroup, ['theme/other']), hasAdults(ofGroup, ['group/t/y'])]).toEqual([true, true, true, false])
})
