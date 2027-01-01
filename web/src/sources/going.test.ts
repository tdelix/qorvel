import { expect, test } from 'vitest'
import { emptyOverlay, FieldWrite, SetAddition } from '../shared/shared.mjs'
import { goingWith } from './going.ts'

const now = 1_800_000_000_000
const clock = (time: number) => `${String(time).padStart(15, '0')}:0000000000:tv`
const field = (record: string, name: string, value: string | number | null, time = 10) => new FieldWrite(record, name, value, clock(time))
const inSet = (record: string, element: string, time: number, removedAt: number | null = null) => new SetAddition(record, element, clock(time), removedAt)
const none = { favourites: 0, groups: 0, playlists: 0, hidden: 0, corrections: 0, places: 0, resumes: 0, seen: 0, reminders: 0 }
const [one, two, other] = ['channel/S/one', 'channel/S/two', 'channel/T/one']

const sources = ['S', 'T'].flatMap((id, at) => [field(`source/${id}`, 'name', `Fictive ${id}`), field(`source/${id}`, 'refresh_interval_ms', 1), field(`source/${id}`, 'created_at', at + 1)])
const overlay = emptyOverlay().mergedWith(
  [
    ...sources,
    field('personal_group/P/G', 'name', 'Evening'),
    field('personal_group/P/gone', 'name', null),
    field('playlist/P/L', 'name', 'Morning'),
    field('channel_meta/S/one', 'name', 'Mine'),
    field('channel_meta/S/one', 'number', 7),
    field('channel_meta/S/one', 'delivered_name', 'Theirs'),
    // Nothing that the user would call a correction, or not any more.
    field('channel_meta/S/two', 'delivered_name', 'Theirs'),
    field('channel_meta/S/two', 'name', null),
    field('channel_meta/S/two', `apart/${other}`, 1),
    field('group_meta/S/g', 'name', 'My group'),
    field('channel_meta/T/one', 'name', 'Stays'),
    field('order/P/favorites', one, 'a'),
    field('order/P/favorites', two, null),
    field('order/P/favorites', other, 'b'),
    field('order/P/group/S/g', one, 'a'),
    field('resume/P/movie/S/m', 'position_ms', 1000),
    field('resume/P/movie/S/ended', 'position_ms', null),
    field('resume/P/movie/T/m', 'position_ms', 1000),
    field('history/P/S/one', 'watched_at', 5, 20),
    field('history/P/S/two', 'watched_at', 5, 30),
    field('history/Q/S/one', 'watched_at', 5, 1),
    field('history_erasure/P', 'erased', 1, 25),
    field('episodes_seen/P/S/serie', 'episode/one', 5),
    field('movies_seen/P/S', 'movie/m', 5),
    field('movies_seen/P/T', 'movie/m', 5),
    ...['a', 'b', 'c'].flatMap((digit, at) => {
      const record = `reminder/P/S/${digit.repeat(64)}`
      // To come, over, and taken off.
      return [field(record, 'channel_key', 'one'), field(record, 'start', at === 2 ? null : now - 1000), field(record, 'stop', at === 1 ? now - 1 : now + 1000)]
    }),
  ],
  [
    inSet('favorites/P', one, 1),
    // The same one, added twice.
    inSet('favorites/P', one, 2),
    inSet('favorites/P', two, 3, 4),
    inSet('favorites/P', other, 5),
    inSet('favorites/Q', two, 6),
    inSet('title_favorites/P', 'movie/S/m', 7),
    inSet('personal_group/P/G', one, 8),
    inSet('personal_group/P/gone', two, 9),
    inSet('playlist/P/L', one, 10),
    inSet('hidden/P', two, 11),
    inSet('hidden/P', 'group/S/g', 12),
    inSet('hidden/P', 'country/BE', 13),
    inSet('hidden_categories/P', 'movie_category/S/c', 14),
  ],
)

test('all that goes with a source is counted once, and nothing that was gone already or that stays', () => {
  expect(goingWith(overlay, { source: 'S' }, now)).toEqual({ favourites: 3, groups: 1, playlists: 1, hidden: 3, corrections: 2, places: 2, resumes: 1, seen: 4, reminders: 1 })
  expect(goingWith(overlay, { source: 'T' }, now)).toEqual({ ...none, favourites: 1, corrections: 1, places: 1, resumes: 1, seen: 1 })
  expect(goingWith(overlay, { source: 'nowhere' }, now)).toEqual(none)
})

test('a source that was deleted comes back neither by what a backup has of it, nor by what a device that did not hear of it says later', () => {
  const after = overlay.mergedWith([], [inSet('deleted_sources', 'S', 50)])
  const backup = after.mergedWith(overlay.writes, overlay.additions)
  const late = backup.mergedWith([field('source/S', 'name', 'Renamed', 90), field('source_index/S', 'digest', 'AA', 90)], [inSet('favorites/P', two, 91)])
  for (const state of [after, backup, late]) {
    expect(state.sources.map(({ id }) => id)).toEqual(['T'])
    expect(state.elementsOf('favorites/P')).toEqual([other])
  }
})

test('what goes with a profile is its own, and neither the names of the channels nor what another profile has', () => {
  expect(goingWith(overlay, { profile: 'P' }, now)).toEqual({ favourites: 3, groups: 1, playlists: 1, hidden: 4, corrections: 0, places: 3, resumes: 2, seen: 4, reminders: 1 })
  expect(goingWith(overlay, { profile: 'Q' }, now)).toEqual({ ...none, favourites: 1, seen: 1 })
})
