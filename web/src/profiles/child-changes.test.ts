import { expect, test } from 'vitest'
import { written, type Change } from '../changes.ts'
import { emptyOverlay, Source, SourceChannel, type Gestures } from '../shared/shared.mjs'
import { settingsIn } from '../settings/registry.ts'
import { isItsOwn } from './child-changes.ts'

const channels = ['1', '2'].map((key, at) => new SourceChannel(key, at, `Fictive ${key}`, null, null, null, 'BE', 'news', false, null, null, 0, null))
const [one, two] = ['channel/s/1', 'channel/s/2']
let last = 0

test('the gestures of the list are those that the rule knows', () => {
  let state = emptyOverlay()
  const make = (does: (gestures: Gestures) => { changes: Change[]; undo: Change[] } | null | undefined) => {
    const made = does(state.gestures('K', [new Source('s', 1, [], channels)]))!
    const said = written(made.changes, () => `000000000000001:${String(++last).padStart(10, '0')}:here`, state)
    state = state.mergedWith(said.fields, said.entries)
    return { does: made.changes.every((change) => isItsOwn(change, 'K')), undoes: made.undo.every((change) => isItsOwn(change, 'K')) }
  }
  const free = { does: true, undoes: true }
  expect(make((its) => its.addFavourites([one!, two!]))).toEqual(free)
  expect(make((its) => its.moveChannels('favorites', [two!], null, one!))).toEqual(free)
  expect(make((its) => its.removeFavourites([one!]))).toEqual(free)
  expect(make((its) => its.createGroup('g', 'Dessins', [one!]))).toEqual(free)
  expect(make((its) => its.createGroup('h', 'Films', []))).toEqual(free)
  expect(make((its) => its.addToGroup('personal_group/g', [two!]))).toEqual(free)
  expect(make((its) => its.moveChannels('personal_group/g', [two!], null, one!))).toEqual(free)
  expect(make((its) => its.moveGroups(['personal_group/h'], null, 'personal_group/g'))).toEqual(free)
  expect(make((its) => its.renameGroup('personal_group/g', 'Animés'))).toEqual(free)
  expect(make((its) => its.removeFromGroup('personal_group/g', [two!]))).toEqual(free)
  expect(make((its) => its.deleteGroup('personal_group/g'))).toEqual(free)
  expect(make((its) => its.moveChannels('country/BE', [two!], null, one!))).toEqual(free)
  expect(make((its) => its.hide([one!, 'country/BE']))).toEqual({ does: true, undoes: false })
  expect(make((its) => its.show([one!])).does).toBe(false)
  expect(make((its) => its.renameChannel(one!, 'Mienne')).does).toBe(false)
  expect(make((its) => its.createPlaylist('p', 'Soir', [one!])).does).toBe(false)
  expect(make((its) => its.addToPlaylist('p', [two!])).does).toBe(false)
})

test('its settings are those that the app lets it choose, and no other', () => {
  expect([...settingsIn('profile')].sort()).toEqual(['accent', 'audio_languages', 'background', 'subtitle_languages', 'ui_language'])
  expect([...settingsIn('layout')].sort()).toEqual(['group_mode', 'group_variants', 'ranking', 'show_numbers', 'simple_names'])
  for (const place of ['profile', 'layout'] as const) for (const field of settingsIn(place)) expect(isItsOwn({ record: `${place}/K`, field, value: null }, 'K'), field).toBe(true)
})

test('a child does to its lists what the app lets it do, and nothing to what is of others', () => {
  const free: Change[] = [
    { record: 'favorites/K', element: 'channel/s/1', isIn: true },
    { record: 'favorites/K', element: 'channel/s/1', isIn: false },
    { record: 'personal_group/K/g', field: 'name', value: 'Dessins' },
    { record: 'personal_group/K/g', field: 'name', value: null },
    { record: 'personal_group/K/g', field: 'position', value: 'V' },
    { record: 'personal_group/K/g', element: 'channel/s/1', isIn: true },
    { record: 'order/K/favorites', field: 'channel/s/1', value: 'V' },
    { record: 'order/K/country/BE', field: 'channel/s/1', value: 'V' },
    { record: 'order/K/personal_group/g', field: 'channel/s/1', value: null },
    { record: 'hidden/K', element: 'channel/s/1', isIn: true },
    { record: 'channel_meta/s/1', field: 'delivered_name', value: 'Une' },
  ]
  for (const change of free) expect(isItsOwn(change, 'K'), JSON.stringify(change)).toBe(true)
  const kept: Change[] = [
    ...free.slice(0, 10).map((change) => ({ ...change, record: change.record.replace('/K', '/A') })),
    // A profile whose name begins as its own.
    { record: 'favorites/Kim', element: 'channel/s/1', isIn: true },
    { record: 'hidden/K', element: 'channel/s/1', isIn: false },
    { record: 'personal_group/K/g', field: 'hidden', value: 0 },
    { record: 'playlist/K/p', field: 'name', value: 'Soir' },
    { record: 'playlist/K/p', element: 'channel/s/1', isIn: true },
    { record: 'order/K/playlist/p', field: 'channel/s/1', value: 'V' },
    { record: 'order/K/playlists', field: 'p', value: 'V' },
    ...['name', 'rating_cap', 'pin_salt', 'created_at'].map((field) => ({ record: 'profile/K', field, value: 'x' })),
    { record: 'layout/A', field: 'ranking', value: 'theme' },
    { record: 'profile/A', field: 'accent', value: 'x' },
    { record: 'device/d', field: 'own/layout/K/ranking', value: 'theme' },
    { record: 'device/d', field: 'set/screen_margin', value: 2 },
    { record: 'profile/K', field: 'is_child', value: 0 },
    { record: 'profile/K', field: 'pin_hash', value: null },
    { record: 'channel_meta/s/1', field: 'name', value: 'Mienne' },
    { record: 'group_meta/s/1', field: 'name', value: 'Mien' },
    { record: 'source/s', field: 'name', value: 'Mienne' },
    { record: 'deleted_sources', element: 's', isIn: true },
  ]
  for (const change of kept) expect(isItsOwn(change, 'K'), JSON.stringify(change)).toBe(false)
})
