// @vitest-environment happy-dom
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { beforeAll, expect, test } from 'vitest'
import { signedValue } from '../crypto/signed-json.ts'
import { written, type Change } from '../changes.ts'
import { openLanguage } from '../language.ts'
import { merged } from '../refused-records.ts'
import { emptyOverlay, FieldWrite, SetAddition, Source, SourceChannel, SourceGroup, type Overlay } from '../shared/shared.mjs'
import { readRecords } from '../sync/records.ts'
import type { Asked } from './item-menu.ts'
import { isAsDrawn } from './gesture.ts'
import { areLinesTheSame, deliveredOf, familiesOf, isAlone, qualitiesTold, regroupingOf, settingAlone } from './qualities.ts'
import { toldOfQuality } from './quality-told.ts'

beforeAll(() => openLanguage())

/** After those of the television, whose list is read below. */
let clocks = 1_900_000_000_000
const clock = () => `${++clocks}`.padStart(15, '0') + ':0000000000:tv'
type Its = { line?: string; quality?: string; rank?: number; tvgId?: string }
const channel = (key: string, order: number, { line = 'x', quality, rank = 6, tvgId }: Its = {}) =>
  new SourceChannel(key, order, `BE: Fictive ${key}`, 'Fictive', 'BE', null, 'BE', 'news', false, tvgId ?? null, line, rank, quality ?? null)
const source = (id: string, channels: SourceChannel[]) => new Source(id, id.length, [new SourceGroup('BE', 'Belgium', 0, false)], channels)
const c = (key: string, of = 's') => `channel/${of}/${key}`
const house = (fields: [string, string, string | number][] = [], hidden: string[] = []): Overlay =>
  emptyOverlay().mergedWith(
    ([['profile/me', 'name', 'Me'], ['profile/me', 'is_child', 0], ['profile/me', 'created_at', 1], ...fields] as const).map(([record, field, value]) => new FieldWrite(record, field, value, clock())),
    hidden.map((item) => new SetAddition('hidden/me', item, clock(), null)),
  )
const linesOf = (overlay: Overlay, delivered: Source[], profile = 'me') => overlay.list(profile, delivered).groups.filter(({ grouping }) => grouping === 'country').flatMap(({ channels }) => channels)
const three = [source('s', [channel('hd', 0, { quality: 'HD', rank: 4 }), channel('4k', 1, { quality: '4K', rank: 0 }), channel('fhd', 2, { quality: 'FHD', rank: 2 })])]
const told = (delivered: Source[], overlay = house()) => linesOf(overlay, delivered).map((line) => qualitiesTold(line, delivered))
const after = (overlay: Overlay, changes: Change[]) => {
  const { fields, entries } = written(changes, clock, overlay)
  return overlay.mergedWith(fields, entries)
}

test('a line tells all of its qualities, the first one played first', () => {
  expect(told(three)).toEqual(['4K, FHD, HD'])
})

test('one alone tells its own, or nothing', () => {
  expect(told([source('s', [channel('a', 0, { line: 'a', quality: 'HD' }), channel('b', 1, { line: 'b' })])])).toEqual(['HD', null])
  // Two that a guide tells apart, as on the TV.
  const apart = [source('s', [channel('a', 0, { quality: 'HD', rank: 4, tvgId: 'a' }), channel('b', 1, { quality: 'FHD', rank: 2, tvgId: 'b' })])]
  expect(told(apart)).toEqual(['HD', 'FHD'])
})

test('what cannot be told by its marks alone is counted', () => {
  expect(told([source('s', [channel('a', 0, { quality: 'HD', rank: 4 }), channel('b', 1, { quality: 'HD', rank: 4 }), channel('c', 2, { quality: '4K', rank: 0 })])])).toEqual(['4K, HD +1'])
  expect(told([source('s', [channel('a', 0), channel('b', 1)])])).toEqual(['2 qualities'])
  // The mark that is there is not that of the first one played.
  expect(told([source('s', [channel('a', 0), channel('b', 1, { quality: 'SD', rank: 8 })])])).toEqual(['Standard, SD'])
  const five = ['4K', '4K HEVC', 'FHD', 'HD', 'SD'].map((quality, at) => channel(quality, at, { quality, rank: at }))
  expect(told([source('s', five)])).toEqual(['4K, 4K HEVC +3'])
})

test('a quality that is hidden by itself is not told of its line', () => {
  expect(told(three, house([], [c('4k')]))).toEqual(['FHD, HD'])
  expect(told(three, house([], [c('4k'), c('hd')]))).toEqual([null])
})

test('the same channel in two sources is two lines, each with its own qualities, whatever was said of them', () => {
  const both = [...three, source('two', [channel('hd', 0, { quality: 'HD', rank: 4 }), channel('sd', 1, { quality: 'SD', rank: 8 })])]
  expect(told(both)).toEqual(['4K, FHD, HD', 'HD, SD'])
  const linked = house([['variant/v', 'main', c('4k')]]).mergedWith([], [new SetAddition('variant/v', c('4k'), clock(), null), new SetAddition('variant/v', c('hd', 'two'), clock(), null)])
  expect(told(both, linked)).toEqual(['4K, FHD, HD', 'HD, SD'])
})

test('one that is separated has a line of its own, and is put back with the others or by undoing it', () => {
  const overlay = house()
  const made = settingAlone({ overlay, delivered: three }, c('4k'), true)!
  expect(made.changes).toEqual([
    { record: 'channel_meta/s/4k', field: 'delivered_name', value: 'BE: Fictive 4k' },
    { record: 'channel_meta/s/4k', field: 'variant_alone', value: 1 },
  ])
  const apart = after(overlay, made.changes)
  expect(isAlone(apart, c('4k'))).toBe(true)
  expect(isAlone(apart, c('hd'))).toBe(false)
  expect(linesOf(apart, three).map(({ id, qualities }) => [id, qualities])).toEqual([[c('4k'), []], [c('fhd'), [c('fhd'), c('hd')]]])
  expect(told(three, after(apart, made.undo))).toEqual(['4K, FHD, HD'])
  const back = settingAlone({ overlay: apart, delivered: three }, c('4k'), false)!
  expect(told(three, after(apart, back.changes))).toEqual(['4K, FHD, HD'])
  // Taken back, it is apart as it was.
  expect(told(three, after(after(apart, back.changes), back.undo))).toHaveLength(2)
})

test('nothing is written of one that is gone, nor of one that is so already', () => {
  const overlay = house([['channel_meta/s/4k', 'variant_alone', 1]])
  expect(settingAlone({ overlay, delivered: three }, c('gone'), true)).toBeNull()
  expect(settingAlone({ overlay, delivered: [] }, c('hd'), true)).toBeNull()
  expect(settingAlone({ overlay, delivered: three }, c('4k'), true)).toBeNull()
  expect(settingAlone({ overlay, delivered: three }, c('hd'), false)).toBeNull()
})

const lineOf = (overlay: Overlay, delivered: Source[], id: string) => linesOf(overlay, delivered).find((line) => line.id === id)!
const alone = (...keys: string[]): [string, string, number][] => keys.map((key) => [`channel_meta/s/${key}`, 'variant_alone', 1])

test('a line knows those that were separated from it, and no others', () => {
  const others = [...three, source('two', [channel('hd', 0, { quality: 'HD', rank: 4 })])]
  const of = (overlay: Overlay, id: string) => regroupingOf(overlay, 'me', others, lineOf(overlay, others, id))
  expect(of(house(), c('4k'))).toEqual({ isAlone: false, separated: [] })
  const apart = house([...alone('4k', 'hd'), ['channel_meta/two/hd', 'variant_alone', 1]])
  // Though it is left with one.
  expect(of(apart, c('fhd'))).toEqual({ isAlone: false, separated: [c('4k'), c('hd')] })
  // One that is apart itself is put back from its own menu.
  expect(of(apart, c('4k'))).toEqual({ isAlone: true, separated: [] })
  expect(of(apart, c('hd', 'two'))).toEqual({ isAlone: false, separated: [] })
  expect(of(house([...alone('4k'), ['layout/me', 'group_variants', 0]]), c('fhd'))).toEqual({ isAlone: false, separated: [] })
})

test('one that is separated is not to go back with others that are gone, or hidden, but is with those that are separated too', () => {
  const isBackOffered = (delivered: Source[], overlay: Overlay) => regroupingOf(overlay, 'me', delivered, lineOf(overlay, delivered, c('4k'))).isAlone
  expect(isBackOffered(three, house(alone('4k')))).toBe(true)
  expect(isBackOffered(three, house(alone('4k'), [c('fhd'), c('hd')]))).toBe(false)
  expect(isBackOffered([source('s', [channel('4k', 1, { quality: '4K', rank: 0 })])], house(alone('4k')))).toBe(false)
  expect(isBackOffered(three, house(alone('4k', 'fhd', 'hd')))).toBe(true)
})

test('the channels that share their line are found among all the others, and nothing else of their source changes', () => {
  const many = [source('s', [channel('hd', 0), channel('other', 1, { line: 'y' }), new SourceChannel('none', 2, 'None', 'None', 'BE', null, 'BE', 'news', false, null, null, 6, null), channel('4k', 3)]), source('two', [channel('hd', 0)])]
  const keys = (ids: string[]) => familiesOf(many, ids).map(({ id, groups, channels }) => [id, groups.length, channels.map(({ key }) => key)])
  expect(keys([c('4k')])).toEqual([['s', 1, ['hd', '4k']]])
  expect(keys([c('none'), c('hd', 'two'), c('gone')])).toEqual([['s', 1, ['none']], ['two', 1, ['hd']]])
})

const withThemes = (themes: Record<string, string | null>) => [
  source('s', [...three[0]!.channels.map((its) => new SourceChannel(its.key, its.order, its.name, its.shown, its.group, null, 'BE', themes[its.key] ?? null, false, null, its.line, its.rank, its.quality))]),
]
/** What is told of a quality that is separated, or put back, by whoever looks at `at`. */
const toldOf = (does: 'separate' | 'regroup', before: Overlay, delivered: Source[], key: string, at = 'country/BE', ranking: 'country' | 'theme' = 'country') => {
  const groups = before.list('me', delivered).groups
  const group = groups.find(({ id }) => id === at)!
  const line = group.channels.find((one) => one.id === c(key) || one.qualities.includes(c(key))) ?? group.channels[0]!
  const overlay = after(before, settingAlone({ overlay: before, delivered }, c(key), does === 'separate')!.changes)
  return toldOfQuality({ does, quality: c(key), named: key, of: { group, channel: line }, profile: 'me' }, { overlay, delivered, ranking })
}

test('what is told of a quality that is separated is where it is now', () => {
  expect(toldOf('separate', house(), three, '4k')).toBe('“4k” has a line of its own.')
  // The theme is that of its line, which it left.
  const themed = withThemes({ hd: 'sport', fhd: 'sport' })
  expect(toldOf('separate', house(), themed, '4k')).toBe('“4k” has a line of its own.')
  expect(toldOf('separate', house(), themed, '4k', 'theme/sport', 'theme')).toBe('“4k” has a line of its own, in “Other”.')
  for (const hidden of ['theme/other', 'theme/', 'country_theme/BE/other']) {
    expect(toldOf('separate', house([], [hidden]), themed, '4k'), hidden).toBe(`“4k” is separated, but hidden with ${hidden.startsWith('country') ? 'Belgium · Other' : 'Other'}.`)
  }
  // Those that it leaves had theirs from it.
  const led = withThemes({ '4k': 'sport' })
  expect(toldOf('separate', house(), led, '4k', 'theme/sport', 'theme')).toBe('“4k” has a line of its own. Its other qualities are in “Other”.')
  expect(toldOf('separate', house([], ['theme/other']), led, '4k')).toBe('“4k” has a line of its own. Its other qualities are hidden with Other.')
})

test('what is told of one that is put back is where its line is, if it has one with others', () => {
  const themed = withThemes({ hd: 'sport', fhd: 'sport' })
  expect(toldOf('regroup', house(alone('4k')), three, '4k')).toBe('“4k” is back with its other qualities.')
  expect(toldOf('regroup', house(alone('4k')), themed, '4k', 'theme/other', 'theme')).toBe('“4k” is back with its other qualities, in “Sport”.')
  expect(toldOf('regroup', house(alone('4k', 'fhd', 'hd')), three, '4k')).toBe('“4k” is no longer separated.')
})

test('a favourite that is separated is told to be in the list when it is no favourite', () => {
  const overlay = house().mergedWith([], [new SetAddition('favorites/me', c('4k'), clock(), null)])
  expect(toldOf('separate', overlay, three, 'hd', 'favorites')).toBe('“hd” has a line of its own, in “Belgium”.')
  expect(toldOf('separate', overlay, three, '4k', 'favorites')).toBe('“4k” has a line of its own. Its other qualities are in “Belgium”.')
})

test('nothing is made of a line that another quality leads now, whichever way it came', () => {
  const shows = house([], [c('4k')])
  const asDrawn = (drawn: Overlay, now: Overlay, id: string, more: object = { does: 'hide', groups: [] }) => isAsDrawn({ many: [id], profile: 'me', ...more } as Asked, drawn, { overlay: now, delivered: three })
  expect(asDrawn(shows, shows, c('fhd'))).toBe(true)
  // Shown again, separated or hidden by itself since.
  expect(asDrawn(shows, house(), c('fhd'))).toBe(false)
  expect(asDrawn(house(), house(alone('4k')), c('4k'))).toBe(false)
  expect(asDrawn(house(), shows, c('4k'))).toBe(false)
  // It leads the same line, with one more or less.
  expect(asDrawn(house(), house([], [c('hd')]), c('4k'))).toBe(true)
  expect(asDrawn(house(alone('4k')), house(), c('4k'))).toBe(true)
  // What does not show stands for itself.
  expect(asDrawn(shows, shows, c('4k'))).toBe(true)
  expect(asDrawn(shows, house(), c('4k'))).toBe(true)
  const country = { does: 'hide', item: 'country/BE', of: { group: {}, channel: { id: c('fhd') } } }
  expect(isAsDrawn({ profile: 'me', ...country } as unknown as Asked, shows, { overlay: house(), delivered: three })).toBe(true)
})

test('a line is no longer the same once a quality joined it or left it, even one that does not lead it', () => {
  const shows = house([], [c('hd')])
  const same = (drawn: Overlay, now: Overlay, ids = [c('4k')]) => areLinesTheSame(ids, 'me', three, drawn, now)
  expect(same(shows, shows)).toBe(true)
  expect(same(shows, house())).toBe(false)
  expect(same(house(), shows)).toBe(false)
  expect(same(house(), house([], [c('4k')])), 'another one leads it').toBe(false)
  expect(same(shows, house([], [c('4k'), c('fhd'), c('hd')])), 'it is hidden already').toBe(false)
})

test('nothing is put beside a line that another quality leads now', () => {
  const shows = house([], [c('4k')])
  const more = [source('s', [...three[0]!.channels, channel('other', 3, { line: 'other' })])]
  const asDrawn = (asked: object, now: Overlay) => isAsDrawn({ profile: 'me', ...asked } as unknown as Asked, shows, { overlay: now, delivered: more })
  const [its, beside] = [c('other'), c('fhd')]
  const between = [{ after: beside, before: null }, { after: null, before: beside }]
  for (const asked of [
    ...between.map((place) => ({ does: 'move', of: { group: {}, channel: { id: its } }, ...place })),
    ...between.map((place) => ({ does: 'beside', many: [its], at: { id: its }, place: { group: {}, channels: [its], ...place } })),
    { does: 'beside', many: [its], at: { id: beside }, place: { group: {}, channels: [its], after: null, before: null } },
    ...between.map((place) => ({ does: 'toEnd', many: [its], places: [{ group: {}, channels: [its], ...place }] })),
  ]) {
    expect(asDrawn(asked, shows)).toBe(true)
    expect(asDrawn(asked, house()), JSON.stringify(asked)).toBe(false)
  }
  // A group is beside groups.
  expect(asDrawn({ does: 'move', of: { group: { id: 'country/BE' } }, after: 'country/FR', before: null }, house())).toBe(true)
})

test('a key with a slash is found, and written as the devices write it', () => {
  const odd = [source('s', [channel('a/b%', 0), channel('c', 1)])]
  const [line] = linesOf(house(), odd)
  expect(deliveredOf(odd, line!.id)?.key).toBe('a/b%')
  expect(settingAlone({ overlay: house(), delivered: odd }, line!.id, true)!.changes[0]).toMatchObject({ record: 'channel_meta/s/a%2Fb%25' })
})

test('on the list that the TV wrote, its lines and the one it separated are the same here', () => {
  type Told = { channels: Record<string, { qualities: string[] }> }
  type Case = { records: object[]; indexes: Record<string, Pick<Source, 'groups' | 'channels'>>; lists: Record<string, Told> }
  const app = JSON.parse(readFileSync(join(import.meta.dirname, '../../../spec/sync/list-v1.json'), 'utf8')) as Case
  const overlay = merged(emptyOverlay(), readRecords(signedValue(new TextEncoder().encode(JSON.stringify(app.records))) as unknown[]))
  const delivered = overlay.sources.map(({ id, createdAt }) => new Source(id, createdAt, app.indexes[id]!.groups, app.indexes[id]!.channels))
  const linesNow = (overlay: Overlay, profile: string) => new Map(overlay.list(profile, delivered).groups.flatMap(({ channels }) => channels.map((line) => [line.id, line] as const)))
  let count = 0
  for (const [profile, { channels }] of Object.entries(app.lists)) {
    for (const [id, line] of linesNow(overlay, profile)) {
      expect(line.qualities).toEqual(channels[id]!.qualities)
      if (line.qualities.length < 2) continue
      count++
      const marks = [...new Set(line.qualities.map((id) => deliveredOf(delivered, id)!.quality ?? 'Standard'))]
      expect(qualitiesTold(line, delivered)?.startsWith(marks[0]!)).toBe(true)
    }
  }
  expect(count).toBeGreaterThan(0)
  const alone = overlay.writes.find(({ field, value }) => field === 'variant_alone' && value === 1)!
  const id = alone.record.replace('channel_meta/', 'channel/')
  expect(isAlone(overlay, id)).toBe(true)
  // Put back then separated from here, it is what the TV had made of it.
  const back = after(overlay, settingAlone({ overlay, delivered }, id, false)!.changes)
  const again = settingAlone({ overlay: back, delivered }, id, true)!.changes
  expect(again).toContainEqual({ record: alone.record, field: alone.field, value: alone.value })
  for (const profile of Object.keys(app.lists)) {
    const its = (overlay: Overlay) => JSON.stringify([...linesNow(overlay, profile).values()].map(({ id, qualities }) => [id, qualities]))
    expect(its(after(back, again))).toBe(its(overlay))
  }
})
