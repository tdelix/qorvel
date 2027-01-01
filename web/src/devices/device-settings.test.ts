import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { beforeEach, expect, test } from 'vitest'
import { written, type Change } from '../changes.ts'
import { nameInClocks } from '../clock.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { remoteFile } from '../remote.ts'
import { emptyOverlay, RemoteSetting, type Overlay } from '../shared/shared.mjs'
import { DeviceSettings, type Edit } from './device-settings.ts'
import { ownRead, type SettingValue } from './own-values.ts'

type Case = { field: string; value: SettingValue; answer: 'applied' | 'refused' | null; told: SettingValue }

const told = JSON.parse(readFileSync(join(import.meta.dirname, '../../../spec/sync/device-settings-v1.json'), 'utf8')) as { card: object; rounds: Case[][] }

const tv = '1'.repeat(32) as Identifier
const bedroom = '2'.repeat(32) as Identifier
const site = '9'.repeat(32) as Identifier
const [profile, source] = ['P', 'S']
const record = `device/${tv}`

let state: Overlay
let time: number
const clockOf = (device: Identifier) => `${String(time).padStart(15, '0')}:0000000000:${nameInClocks(device)}`

function write(changes: Change[], by: Identifier = site) {
  const { fields, entries } = written(changes, () => (time++, clockOf(by)), state)
  state = state.mergedWith(fields, entries)
}

const field = (name: string, value: SettingValue, of = record): Change => ({ record: of, field: name, value })
const now = (opened = profile!) => new DeviceSettings(state, opened)
const make = (edit: Edit | null) => {
  expect(edit).not.toBeNull()
  write(edit!.changes)
}

/** What the television says once it read what was written: its answer, and what it has if that is something else, with one clock value. */
function answer(name: string, result: 'applied' | 'refused', has?: SettingValue) {
  const asked = state.writes.find((one) => one.record === record && one.field === name)!
  write([field(`ack/${name}`, `${asked.clock}/${result}`), ...(has === undefined ? [] : [field(name, has)])], tv)
}

beforeEach(() => {
  state = emptyOverlay()
  time = 1_800_000_000_000
  for (const [name, value] of Object.entries({ name: 'Fictive', created_at: 1 })) write([field(name, value, `profile/${profile}`)])
  for (const [name, value] of Object.entries({ name: 'Fictive panel', refresh_interval_ms: 1, created_at: 1 })) write([field(name, value, `source/${source}`)])
  write([field('about/model', 'Fictive TV'), field('about/app_version', '0.1'), field('about/render_level', 'rich'), field('about/settings', JSON.stringify(told.card))], tv)
})

/** What the site makes of a value that somebody asks for, given as the record of the device has it. */
function edited(name: string, value: SettingValue): Edit | null {
  const [, channel] = /^set\/engine\.(.*)$/.exec(name) ?? []
  if (channel) return now().setEngine(tv, [channel], value as string | null)
  if (name.startsWith('set/')) return now().set(tv, name.slice(4), value)
  const [, , id, key] = name.split('/') as [string, string, string, string]
  return value === null ? now().follow(tv, id, [key]) : now().setOwn(tv, id, key, ownRead(key, value))
}

test('the site writes what a television takes as it is, and nothing else', () => {
  expect(told.rounds.map((round) => round.length)).toEqual([17, 17, 16, 6, 4])
  for (const round of told.rounds) {
    for (const { field: named, value, answer: said, told: has } of round) {
      const name = named.replace('{profile}', profile).replace('{source}', source)
      const label = `${name} ${value}`
      const edit = edited(name, value)
      if (said === 'applied' && has === value) {
        expect(edit?.changes, label).toEqual([field(name, value)])
        make(edit)
        answer(name, said)
      } else {
        expect(edit, label).toBeNull()
        write([field(name, value)])
        if (said) answer(name, said, has)
      }
      expect(state.writes.find((one) => one.record === record && one.field === name)?.value ?? null, label).toBe(has)
    }
  }
})

test('a device says what it is and which settings it has', () => {
  expect(now().card(tv)).toEqual({ model: 'Fictive TV', appVersion: '0.1', renderLevel: 'rich' })
  expect(now().settings(tv).map(({ key }) => key)).toEqual(['render_setting', 'screen_margin', 'remote_mapping', 'double_press_millis', 'idle_stop_hours', 'start_screen', 'update_channel'])
  expect(now().settings(tv)[1]).toEqual({ key: 'screen_margin', heading: 'picture', choices: { from: 0, to: 5 }, value: null, isUnknown: false, standing: 'settled' })
  expect(now().engineChoices(tv)).toEqual(['media3', 'libvlc'])
})

test('nothing is written for a device that says nothing of itself', () => {
  for (const said of [null, 'not a card', '[]', 'null']) {
    write([field('about/settings', said)], tv)
    expect(now().card(tv), `${said}`).toBeNull()
    expect(now().settings(tv)).toEqual([])
    expect([now().set(tv, 'screen_margin', 1), now().setEngine(tv, [`channel/${source}/one`], 'libvlc'), now().setOwn(tv, profile, 'accent', null)]).toEqual([null, null, null])
    expect([now().keepOwn(tv, profile, ['accent']), now().follow(tv, profile, ['accent'])]).toEqual([null, null])
  }
})

test('what this version does not know of a device is neither shown nor written', () => {
  const card = { of_later: { among: ['a'] }, screen_margin: { shapes: 3 }, start_screen: { among: [1] }, idle_stop_hours: { from: 4, to: 0 }, update_channel: { among: ['test'] } }
  write([field('about/settings', JSON.stringify(card)), field('set/of_later', 'a'), field('set/screen_margin', 2), field('about/model', null)], tv)
  expect(now().card(tv)?.model).toBeNull()
  expect(now().settings(tv).map(({ key }) => key)).toEqual(['update_channel'])
  expect([now().set(tv, 'of_later', null), now().set(tv, 'screen_margin', null), now().setEngine(tv, [`channel/${source}/one`], null)]).toEqual([null, null, null])
  expect(now().set(tv, 'update_channel', 'stable'), 'the choices are those of the device').toBeNull()
})

test('a value waits until the device answers for it', () => {
  const margin = () => now().settings(tv).find(({ key }) => key === 'screen_margin')!
  write([field('set/screen_margin', 1)], tv)
  expect(margin()).toMatchObject({ value: 1, standing: 'settled' })

  make(now().set(tv, 'screen_margin', 2))
  expect(margin()).toMatchObject({ value: 2, standing: 'waiting' })
  answer('set/screen_margin', 'applied')
  expect(margin()).toMatchObject({ value: 2, standing: 'applied' })

  make(now().set(tv, 'screen_margin', 3))
  expect(margin(), 'the former answer is for another value').toMatchObject({ value: 3, standing: 'waiting' })
  answer('set/screen_margin', 'refused', 2)
  expect(margin()).toMatchObject({ value: 2, standing: 'refused' })

  write([field('set/screen_margin', 4)], tv)
  expect(margin(), 'chosen there since').toMatchObject({ value: 4, standing: 'settled' })
})

test('a value that the device brought back within its bounds is applied, as it has it', () => {
  write([field('set/double_press_millis', 900)])
  answer('set/double_press_millis', 'applied', 600)
  expect(now().settings(tv).find(({ key }) => key === 'double_press_millis')).toMatchObject({ value: 600, standing: 'applied' })
})

test('a change is taken back to what was there', () => {
  write([field('set/start_screen', 'guide')], tv)
  const edit = now().set(tv, 'start_screen', 'list')
  expect(edit).toEqual({ changes: [field('set/start_screen', 'list')], undo: [field('set/start_screen', 'guide')] })
  expect(now().set(tv, 'start_screen', 'guide'), 'it has it already').toBeNull()
  expect(now().set(tv, 'screen_margin', null), 'nothing is chosen').toBeNull()
  expect(now().set(tv, 'screen_margin', 2.5)).toBeNull()
  expect(now().set(tv, 'screen_margin', 2)!.undo).toEqual([field('set/screen_margin', null)])
})

test('what the keys of a remote do is neither shown nor written', () => {
  write([field('set/remote_mapping', '{}')], tv)
  expect(now().settings(tv).find(({ key }) => key === 'remote_mapping')).toMatchObject({ choices: { format: 1 }, value: null, isUnknown: true })
  expect([now().set(tv, 'remote_mapping', '{"format":1}'), now().set(tv, 'remote_mapping', null)]).toEqual([null, null])
})

test('the engine of several channels is written at once', () => {
  const [one, two] = [`channel/${source}/one`, `channel/${source}/two%2Fb`]
  make(now().setEngine(tv, [one, two, one], 'libvlc'))
  expect(now().engines(tv)).toEqual([one, two].map((channel) => ({ channel, value: 'libvlc', standing: 'waiting' })))
  make(now().setEngine(tv, [one, two], null))
  expect(now().engines(tv)).toEqual([])
  for (const channels of [[], ['channel/gone/one'], [one, 'category/S/one'], ['channel/S'], ['one']]) expect(now().setEngine(tv, channels, 'media3'), `${channels}`).toBeNull()
})

test('a device takes no more engines of a source than it keeps', () => {
  const channel = (at: number) => `channel/${source}/c${at}`
  write(Array.from({ length: 999 }, (_, at) => field(`set/engine.${channel(at)}`, 'media3')), tv)
  expect(now().setEngine(tv, [channel(999), channel(1000)], 'libvlc')).toBeNull()
  make(now().setEngine(tv, [channel(999)], 'libvlc'))
  expect(now().setEngine(tv, [channel(1000)], 'libvlc')).toBeNull()
  expect(now().setEngine(tv, [channel(1), channel(2)], 'libvlc')?.changes, 'those it has still change').toHaveLength(2)
  make(now().setEngine(tv, [channel(1)], null))
  expect(now().setEngine(tv, [channel(1000)], 'libvlc')?.changes).toHaveLength(1)
})

test('those that are put back at once make room for as many', () => {
  const channel = (at: number) => `channel/${source}/c${at}`
  write(Array.from({ length: 1000 }, (_, at) => field(`set/engine.${channel(at)}`, 'media3')), tv)
  const asked = (added: number[]) => new Map<string, string | null>([...added.map((at) => [channel(at), 'libvlc'] as const), [channel(1), null], [channel(2), null]])
  expect(now().setEngines(tv, asked([1000, 1001]))?.changes).toHaveLength(4)
  expect(now().setEngines(tv, asked([1000, 1001, 1002]))).toBeNull()
})

const own = (key: string, device = tv) => now().own(device, profile).find((one) => one.key === key)!

test('a device follows the others until it keeps a value for itself', () => {
  write([field('accent', '#102030', `profile/${profile}`), field('show_numbers', 1, `layout/${profile}`)])
  expect(own('accent')).toEqual({ key: 'accent', heading: 'appearance', isOwn: false, value: '#102030', isUnknown: false, shared: '#102030', isSharedUnknown: false, standing: 'settled' })

  const edit = now().keepOwn(tv, profile, ['accent', 'ranking', 'show_numbers'])
  expect(edit?.changes).toEqual([field(`own/profile/${profile}/accent`, '#102030'), field(`own/layout/${profile}/ranking`, ''), field(`own/layout/${profile}/show_numbers`, 1)])
  make(edit)
  write([field('accent', '#ffffff', `profile/${profile}`)])
  expect(own('accent')).toMatchObject({ isOwn: true, value: '#102030', shared: '#ffffff', standing: 'waiting' })
  expect(own('ranking')).toMatchObject({ isOwn: true, value: null })
  expect(now().keepOwn(tv, profile, ['accent']), 'it has its own already').toBeNull()
  expect(now().keepers([tv, bedroom], profile, 'accent')).toEqual([tv])

  const back = now().follow(tv, profile, ['accent', 'ranking', 'background'])!
  expect(back.undo).toEqual([field(`own/profile/${profile}/accent`, '#102030'), field(`own/layout/${profile}/ranking`, '')])
  make(back)
  expect(own('accent')).toMatchObject({ isOwn: false, value: '#ffffff', standing: 'waiting' })
  write(back.undo)
  expect(own('accent')).toMatchObject({ isOwn: true, value: '#102030' })
})

test('no subtitles, nothing chosen and following the others are three things', () => {
  write([field('subtitle_languages', '', `profile/${profile}`)])
  expect(own('subtitle_languages')).toMatchObject({ isOwn: false, value: '' })
  const name = `own/profile/${profile}/subtitle_languages`
  expect(now().keepOwn(tv, profile, ['subtitle_languages'])?.changes).toEqual([field(name, 'none')])
  make(now().setOwn(tv, profile, 'subtitle_languages', ''))
  expect(own('subtitle_languages')).toMatchObject({ isOwn: true, value: '' })
  const nothing = now().setOwn(tv, profile, 'subtitle_languages', null)!
  expect(nothing).toEqual({ changes: [field(name, '')], undo: [field(name, 'none')] })
  make(nothing)
  expect(own('subtitle_languages')).toMatchObject({ isOwn: true, value: null })
  expect(now().setOwn(tv, profile, 'audio_languages', ''), 'a sound is always played').toBeNull()
})

test('all the settings that are kept or followed at once, or none', () => {
  write([field('accent', 'a colour of later', `profile/${profile}`)])
  expect(now().keepOwn(tv, profile, ['ranking', 'accent']), 'the device would refuse one').toBeNull()
  expect(now().follow(tv, profile, ['ranking', 'name'])).toBeNull()
  for (const key of ['name', 'is_child', 'pin_hash', 'rating_cap', 'screen_margin', 'toString']) {
    expect([now().setOwn(tv, profile, key, 1), now().keepOwn(tv, profile, [key])], key).toEqual([null, null])
  }
  expect(now().keepOwn(tv, 'gone', ['ranking'])).toBeNull()
  expect(now().own(tv, profile)).toHaveLength(10)
})

test('a value that no app would have chosen is said unknown, and not given', () => {
  const setting = (key: string) => now().settings(tv).find((one) => one.key === key)
  for (const [key, value] of Object.entries({ screen_margin: 'a long story', start_screen: 'cinema', idle_stop_hours: -4, render_setting: 1 })) {
    write([field(`set/${key}`, value)])
    expect(setting(key), key).toMatchObject({ value: null, isUnknown: true, standing: 'waiting' })
  }
  expect(now().set(tv, 'start_screen', 'guide')?.changes, 'another one may still be chosen').toHaveLength(1)
  expect(now().set(tv, 'start_screen', null)?.changes, 'or none').toHaveLength(1)

  write([field(`set/engine.channel/${source}/one`, 'a long story')])
  expect(now().engines(tv)).toEqual([{ channel: `channel/${source}/one`, value: null, standing: 'waiting' }])
})

test('neither is one of a profile, kept or shared', () => {
  write([field('background', 'sepia', `profile/${profile}`), field('show_numbers', 2, `layout/${profile}`), field(`own/profile/${profile}/accent`, 'a long story')])
  expect(own('background')).toMatchObject({ isOwn: false, value: null, isUnknown: true, shared: null, isSharedUnknown: true })
  expect(own('show_numbers')).toMatchObject({ value: null, isUnknown: true })
  expect(own('accent')).toMatchObject({ isOwn: true, value: null, isUnknown: true, shared: null, isSharedUnknown: false })
  expect(now().keepOwn(tv, profile, ['ranking', 'background']), 'nothing chosen is not what they share').toBeNull()
})

test('a profile of a child reads the settings of the devices and changes none', () => {
  write([field('name', 'Fictive child', 'profile/C'), field('created_at', 2, 'profile/C'), field('is_child', 1, 'profile/C'), field('set/screen_margin', 2)])
  const [adult, child] = [now(), now('C')]
  expect([adult.isHeld, child.isHeld]).toEqual([false, true])
  expect(child.settings(tv)).toEqual(adult.settings(tv))
  expect(child.own(tv, 'C')).toHaveLength(10)
  const asked = (settings: DeviceSettings) => [
    settings.set(tv, 'screen_margin', 3),
    settings.setEngine(tv, [`channel/${source}/one`], 'libvlc'),
    settings.setOwn(tv, 'C', 'accent', '#102030'),
    settings.keepOwn(tv, profile, ['accent']),
  ]
  expect(asked(child)).toEqual([null, null, null, null])
  expect(asked(adult).every((edit) => edit !== null), 'an adult may, for the child too').toBe(true)
})

test('what the device has not answered for yet is counted, whoever wrote it', () => {
  write([field('set/screen_margin', 1)], tv)
  expect(now().waiting(tv)).toBe(0)
  write([field('set/screen_margin', 2), field('set/start_screen', 'guide'), field(`own/profile/${profile}/accent`, '#102030')])
  expect([now().waiting(tv), now().waiting(bedroom)]).toEqual([3, 0])
  answer('set/screen_margin', 'applied')
  answer('set/start_screen', 'refused', null)
  expect(now().waiting(tv)).toBe(1)
})

test('what became of several values is counted', () => {
  const fields = ['set/screen_margin', 'set/idle_stop_hours', 'set/start_screen']
  write([field(fields[0]!, 3), field(fields[1]!, 2), field(fields[2]!, 'guide')])
  expect(now().answers(tv, fields)).toEqual({ waiting: 3, refused: 0 })
  answer(fields[0]!, 'applied')
  answer(fields[1]!, 'refused', 1)
  expect(now().answers(tv, fields)).toEqual({ waiting: 1, refused: 1 })
})

test('a line is read by what was chosen for one of its qualities, and all of them are changed, unless it changed since', () => {
  const line = ['hd', '4k'].map((key) => `channel/${source}/${key}`)
  const engine = () => now().engineOf(tv, line)
  expect(engine()).toEqual({ value: null, isUnknown: false, standing: 'settled' })
  write([field(`set/engine.${line[1]}`, 'libvlc')], tv)
  expect(engine()).toEqual({ value: 'libvlc', isUnknown: false, standing: 'settled' })
  const edit = now().setEngineOf(tv, line, engine(), 'media3')
  expect(edit).toEqual({ changes: line.map((id) => field(`set/engine.${id}`, 'media3')), undo: [field(`set/engine.${line[0]}`, null), field(`set/engine.${line[1]}`, 'libvlc')] })
  expect(now().setEngineOf(tv, line, { value: 'media3', isUnknown: false }, null), 'another one was read').toBeNull()
  make(edit)
  expect(engine()).toEqual({ value: 'media3', isUnknown: false, standing: 'waiting' })
  write([field(`set/engine.${line[0]}`, 'of_later')], tv)
  expect(engine()).toMatchObject({ value: null, isUnknown: true })
  expect(now().setEngineOf(tv, line, { value: null, isUnknown: false }, 'libvlc')).toBeNull()
  expect(now().setEngineOf(tv, line, engine(), null)?.changes).toEqual(line.map((id) => field(`set/engine.${id}`, null)))
})

const remoteKey = 'set/remote_mapping'
const [green, red] = [new RemoteSetting('live', 184, 'SHORT', 'GUIDE'), new RemoteSetting(null, 183, 'LONG', 'SEARCH')]
const press = { context: 'live', key: 184, gesture: 'SHORT' } as const

test('a key of the remote is set on what the device has now, unless that key changed since', () => {
  expect(now().remote(tv)).toEqual({ settings: [], standing: 'settled' })
  expect(now().setKey(tv, press, null, 'GUIDE')?.changes).toEqual([field(remoteKey, remoteFile([green]))])
  write([field(remoteKey, remoteFile([green, red]))], tv)
  expect(now().remote(tv)?.settings).toHaveLength(2)
  // The other one came since the page was drawn: it stays.
  expect(now().setKey(tv, press, 'GUIDE', 'EXIT')).toEqual({
    changes: [field(remoteKey, remoteFile([red, new RemoteSetting('live', 184, 'SHORT', 'EXIT')]))],
    undo: [field(remoteKey, remoteFile([green, red]))],
  })
  expect(now().setKey(tv, press, null, 'EXIT'), 'it was set since').toBeNull()
  expect(now().setKey(tv, press, 'GUIDE', 'GUIDE')).toBeNull()
  // The last one that is given back leaves the remote as it comes.
  write([field(remoteKey, remoteFile([green]))], tv)
  expect(now().setKey(tv, press, 'GUIDE', null)?.changes).toEqual([field(remoteKey, null)])
})

test('a key that keeps its role is not set, nor any on what cannot be read, or on a device without a remote', () => {
  expect(now().setKey(tv, { context: 'guide', key: 23, gesture: 'SHORT' }, null, 'SEARCH')).toBeNull()
  expect(now().setKey(tv, press, null, 'DANCE')).toBeNull()
  write([field(remoteKey, '{"format":2}')], tv)
  expect(now().remote(tv)).toEqual({ settings: null, standing: 'settled' })
  expect(now().setKey(tv, press, null, 'EXIT')).toBeNull()
  for (const card of [{ screen_margin: { from: 0, to: 5 } }, { remote_mapping: { format: 2 } }]) {
    write([field('about/settings', JSON.stringify(card))], tv)
    expect(now().remote(tv)).toBeNull()
    expect([now().setKey(tv, press, null, 'EXIT'), now().setRemote(tv, null, [green]), now().resetRemote(tv, [])]).toEqual([null, null, null])
  }
})

test('a whole remote takes the place of the one that was looked at, and of no other', () => {
  write([field(remoteKey, remoteFile([green]))], tv)
  expect(now().setRemote(tv, [green], [red])?.changes).toEqual([field(remoteKey, remoteFile([red]))])
  expect(now().setRemote(tv, [], [red]), 'another one is there').toBeNull()
  expect(now().setRemote(tv, [green], [green]), 'it has it already').toBeNull()
  // One that this site cannot read is replaced by whoever saw that.
  write([field(remoteKey, '{"format":2}')], tv)
  expect(now().setRemote(tv, null, [red])?.changes).toEqual([field(remoteKey, remoteFile([red]))])
  expect(now().setRemote(tv, null, [red])?.undo).toEqual([field(remoteKey, '{"format":2}')])
  const many = Array.from({ length: 1200 }, (_, key) => new RemoteSetting('live', 1000 + key, 'SHORT', 'PREVIOUS_CHANNEL'))
  expect(remoteFile(many).length).toBeGreaterThan(64 * 1024)
  expect(now().setRemote(tv, null, many), 'more than a device takes').toBeNull()
})

test('the remote and its delay are as they came again', () => {
  expect(now().resetRemote(tv, []), 'they are').toBeNull()
  write([field(remoteKey, remoteFile([green])), field('set/double_press_millis', 400)], tv)
  expect(now().resetRemote(tv, [green])).toEqual({ changes: [field(remoteKey, null), field('set/double_press_millis', null)], undo: [field(remoteKey, remoteFile([green])), field('set/double_press_millis', 400)] })
  expect(now().resetRemote(tv, [])).toBeNull()
  write([{ record: 'profile/kid', field: 'is_child', value: 1 }])
  expect([now('kid').resetRemote(tv, [green]), now('kid').setKey(tv, press, 'GUIDE', null), now('kid').setRemote(tv, [green], [])]).toEqual([null, null, null])
})
