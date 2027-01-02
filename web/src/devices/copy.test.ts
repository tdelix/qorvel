// @vitest-environment happy-dom
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { beforeAll, beforeEach, expect, test } from 'vitest'
import { written, type Change } from '../changes.ts'
import { nameInClocks } from '../clock.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { openLanguage } from '../language.ts'
import { remoteFile } from '../remote.ts'
import { emptyOverlay, RemoteSetting, Source, SourceChannel, SourceGroup, type Overlay } from '../shared/shared.mjs'
import { copyOf, countOf, editOf, planOf, sectionsOf } from './copy.ts'
import { DeviceSettings } from './device-settings.ts'
import type { SettingValue } from './own-values.ts'

// What a device is given of the settings of another: all of it is told before it is written, and nothing that it cannot have.

const { card } = JSON.parse(readFileSync(join(import.meta.dirname, '../../../spec/sync/device-settings-v1.json'), 'utf8')) as { card: Record<string, object> }
const phoneCard = Object.fromEntries(Object.entries({ ...card, start_screen: { among: ['list'] } }).filter(([key]) => ['render_setting', 'engine', 'idle_stop_hours', 'update_channel', 'start_screen'].includes(key)))
const [tv, bedroom, phone] = ['1', '2', '3'].map((digit) => digit.repeat(32)) as [Identifier, Identifier, Identifier]
const profile = 'P'
let state: Overlay
let time: number

const write = (changes: Change[]) => {
  const { fields, entries } = written(changes, () => `${String(time++).padStart(15, '0')}:0000000000:${nameInClocks('9'.repeat(32) as Identifier)}`, state)
  state = state.mergedWith(fields, entries)
}
const set = (record: string, fields: Record<string, SettingValue>) => write(Object.entries(fields).map(([field, value]) => ({ record, field, value })))
const on = (device: Identifier, fields: Record<string, SettingValue>) => set(`device/${device}`, fields)
const channel = (key: string, name: string) => new SourceChannel(key, 0, name, name, 'g', null, 'BE', 'news', false, null, null, 0, null)
const delivered = [new Source('S', 1, [new SourceGroup('g', 'G', 0, false)], [channel('one', 'Fictive One'), channel('two', 'Fictive Two')])]
const engine = (key: string) => `set/engine.channel/S/${key}`
let closed: string | null = null
const read = () => ({ settings: new DeviceSettings(state, profile), overlay: state, delivered, profile, isClosed: (id: string) => id === closed })
const copied = (to: Identifier) => copyOf(read(), tv, to)
const told = (to: Identifier, heading: string) => copied(to).get(heading)?.changes.map(({ name, before, after }) => `${name}: ${before} > ${after}`) ?? []
const left = (to: Identifier) => [...copied(to).values()].flatMap((one) => one.left.map(({ name, why }) => `${name}: ${why}`))
const plan = (devices = [bedroom], isTicked = (_: string) => true) => planOf(read(), tv, devices, isTicked)

beforeAll(openLanguage)
beforeEach(() => {
  state = emptyOverlay()
  closed = null
  time = 1_800_000_000_000
  set(`profile/${profile}`, { name: 'Viewer', created_at: 1 })
  set('source/S', { name: 'House', refresh_interval_ms: 1, created_at: 1 })
  for (const device of [tv, bedroom]) on(device, { 'about/settings': JSON.stringify(card), 'about/model': 'Fictive TV' })
  on(phone, { 'about/settings': JSON.stringify(phoneCard), 'about/model': 'Fictive phone' })
})

test('two devices that are set alike have nothing to give each other', () => {
  expect([countOf(plan([bedroom, phone])), left(bedroom), left(phone)]).toEqual([0, [], []])
  on(tv, { 'set/render_setting': 'auto' })
  expect(countOf(plan()), 'automatic is what it was').toBe(0)
  expect(editOf(plan(), plan())).toBeNull()
  expect([...sectionsOf(read().settings, tv)].sort()).toEqual(['app', 'appearance', 'lists', 'picture', 'playback', 'previews', 'remote'])
})

test('what is set on the device is told and written, and what is set there alone is as it came again', () => {
  on(tv, { 'set/idle_stop_hours': 2, 'set/render_setting': 'light' })
  on(bedroom, { 'set/render_setting': 'rich', 'set/screen_margin': 3 })
  expect(told(bedroom, 'picture')).toEqual(['Visual effects: Rich > Light', 'Screen margins: 3% > As it came'])
  const all = plan()
  expect(editOf(plan(), all)).toEqual({
    changes: expect.arrayContaining(Object.entries({ 'set/idle_stop_hours': 2, 'set/render_setting': 'light', 'set/screen_margin': null }).map(([field, value]) => ({ record: `device/${bedroom}`, field, value }))),
    undo: expect.arrayContaining(Object.entries({ 'set/idle_stop_hours': null, 'set/render_setting': 'rich', 'set/screen_margin': 3 }).map(([field, value]) => ({ record: `device/${bedroom}`, field, value }))),
  })
  write(editOf(plan(), all)!.changes)
  expect(countOf(plan())).toBe(0)
  const some = plan([bedroom], (heading) => heading !== 'picture')
  expect(some[0]!.sections.map(([heading]) => heading)).not.toContain('picture')
})

test('a phone is given only what it says it can do', () => {
  on(tv, { 'set/idle_stop_hours': 2, 'set/screen_margin': 3, 'set/start_screen': 'guide', 'set/remote_mapping': remoteFile([new RemoteSetting('live', 184, 'SHORT', 'GUIDE')]) })
  const edit = editOf(plan([phone]), plan([phone]))!
  expect(edit.changes).toEqual([{ record: `device/${phone}`, field: 'set/idle_stop_hours', value: 2 }])
  expect(left(phone).sort()).toEqual(['Buttons of the remote: unable', 'Screen at start: unable', 'Screen margins: unable'])
})

test('what this version cannot read is not brought anywhere', () => {
  on(tv, { 'set/render_setting': 'dazzling', 'set/remote_mapping': '{"format":2}', [engine('one')]: 'of_later' })
  on(bedroom, { 'set/render_setting': 'light' })
  expect(countOf(plan())).toBe(0)
  expect(left(bedroom)).toEqual(['Visual effects: unknown', expect.stringMatching(/Fictive One: unknown$/), 'Buttons of the remote: unknown'])
})

test('of a profile, the values that the device keeps for itself are brought, and one that it does not keep follows again', () => {
  set(`profile/${profile}`, { audio_languages: 'nl' })
  on(tv, { [`own/profile/${profile}/audio_languages`]: 'fr,en', [`own/layout/${profile}/show_numbers`]: 1 })
  on(bedroom, { [`own/layout/${profile}/ranking`]: 'theme' })
  expect(told(bedroom, 'playback')).toEqual([expect.stringMatching(/: Dutch \(.+\) > French, English \(.+\)$/)])
  expect(editOf(plan(), plan())!.changes).toEqual(
    expect.arrayContaining([
      { record: `device/${bedroom}`, field: `own/profile/${profile}/audio_languages`, value: 'fr,en' },
      { record: `device/${bedroom}`, field: `own/layout/${profile}/show_numbers`, value: 1 },
      { record: `device/${bedroom}`, field: `own/layout/${profile}/ranking`, value: null },
    ]),
  )
  set('profile/kid', { name: 'Kid', created_at: 2 })
  expect(told(bedroom, 'playback')[0]).toMatch(/^Viewer/)
})

test('the remote is told press by press, and written whole', () => {
  const [green, red] = [new RemoteSetting('live', 184, 'SHORT', 'GUIDE'), new RemoteSetting(null, 183, 'LONG', 'SEARCH')]
  on(tv, { 'set/remote_mapping': remoteFile([green]) })
  on(bedroom, { 'set/remote_mapping': remoteFile([red]) })
  expect(told(bedroom, 'remote')).toHaveLength(2)
  expect(editOf(plan(), plan())!.changes).toEqual([{ record: `device/${bedroom}`, field: 'set/remote_mapping', value: remoteFile([green]) }])
  on(bedroom, { 'set/remote_mapping': '{"format":2}' })
  expect([told(bedroom, 'remote'), left(bedroom)], 'there is no telling what would go').toEqual([[], ['Buttons of the remote: unknown']])
})

test('a remote that no longer opens the lists with the keys that every one has is told to be so', () => {
  const none = (keys: number[]) => remoteFile(keys.map((key) => new RemoteSetting('live', key, 'SHORT', 'NONE')))
  on(tv, { 'set/remote_mapping': none([21, 22]) })
  expect(copied(bedroom).get('remote')?.isLocking).toBe(false)
  on(tv, { 'set/remote_mapping': none([21, 22, 4]) })
  expect(copied(bedroom).get('remote')?.isLocking).toBe(true)
})

test('the versions that the app is offered are apart from the other settings of the app', () => {
  on(tv, { 'set/update_channel': 'test', 'set/start_screen': 'guide' })
  expect([told(bedroom, 'app').length, told(bedroom, 'previews')]).toEqual([1, ['Test versions: As it came > On']])
  expect(planOf(read(), tv, [bedroom], (heading) => heading !== 'previews')[0]!.sections.flatMap(([, { edit }]) => edit.changes)).toEqual([{ record: `device/${bedroom}`, field: 'set/start_screen', value: 'guide' }])
})

test('engines go channel by channel, and those of channels that are not to be named stay', () => {
  on(tv, { [engine('one')]: 'libvlc', [engine('gone')]: 'media3' })
  on(bedroom, { [engine('two')]: 'media3' })
  expect(told(bedroom, 'picture')).toEqual([expect.stringMatching(/Fictive One: Automatic > libVLC$/), expect.stringMatching(/Fictive Two: Media3 > Automatic$/)])
  expect(editOf(plan(), plan())!.changes).toEqual([
    { record: `device/${bedroom}`, field: engine('one'), value: 'libvlc' },
    { record: `device/${bedroom}`, field: engine('two'), value: null },
  ])
  expect(left(bedroom)).toHaveLength(1)
  on(phone, { 'about/settings': JSON.stringify({ engine: { among: ['media3'] } }) })
  expect([told(phone, 'picture'), left(phone)]).toEqual([[], expect.arrayContaining([expect.stringMatching(/Fictive One: unable$/)])])
})

test('nothing is written of a list that is not what it was, here or there', () => {
  on(tv, { 'set/idle_stop_hours': 2 })
  const drawn = plan([bedroom, phone])
  expect(editOf(plan([bedroom, phone]), drawn)!.changes).toHaveLength(2)
  on(phone, { 'set/idle_stop_hours': 1 })
  expect(editOf(plan([bedroom, phone]), drawn), 'the one that it goes to').toBeNull()
  on(phone, { 'set/idle_stop_hours': null })
  expect(editOf(plan([bedroom, phone]), drawn), 'it is as it was').not.toBeNull()
  on(tv, { 'set/idle_stop_hours': 3 })
  expect(editOf(plan([bedroom, phone]), drawn), 'the one that it comes from').toBeNull()
})

test('a child brings nothing anywhere', () => {
  on(tv, { 'set/idle_stop_hours': 2 })
  set('profile/kid', { name: 'Kid', is_child: 1, created_at: 2 })
  const held = planOf({ ...read(), settings: new DeviceSettings(state, 'kid') }, tv, [bedroom], () => true)
  expect(editOf(held, held)).toBeNull()
})

test('what a closed profile has of its own is neither told nor written, and a plan that was drawn open is not carried out', () => {
  set('profile/Q', { name: 'Mamie', created_at: 2 })
  on(tv, { 'own/layout/Q/ranking': 'theme', [`own/layout/${profile}/ranking`]: 'theme' })
  const open = plan()
  expect(countOf(open)).toBe(2)
  closed = 'Q'
  expect(JSON.stringify(plan())).not.toContain('Mamie')
  expect(editOf(plan(), plan())!.changes).toEqual([{ record: `device/${bedroom}`, field: `own/layout/${profile}/ranking`, value: 'theme' }])
  expect(editOf(plan(), open)).toBeNull()
})
