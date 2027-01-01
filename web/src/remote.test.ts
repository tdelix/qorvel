// The remotes of spec/sync/remote-v1.json: the site is to show what the TV does with them, and to write the files that the TV reads.
// The app's own tests read the same file.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect, test } from 'vitest'
import { differencesOf, leadsToLists, ownAction, readRemote, remoteFile, withAction, type RemoteFile } from './remote.ts'
import { Remote, remoteScreens, RemoteSetting } from './shared/shared.mjs'

type Press = { context: string | null; key: number; gesture: string }
type Cell = Press & { action: string | null; protected: boolean; choices?: (string | null)[] }
type Case = { name: string; file: RemoteFile; cells: Cell[] }

const told = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/remote-v1.json'), 'utf8')) as { version: number; cases: Case[]; refused: (Press & { action: string })[] }

const settingsOf = ({ overrides, global }: RemoteFile) => [
  ...overrides.map((it) => new RemoteSetting(it.context, it.key, it.gesture, it.action)),
  ...global.map((it) => new RemoteSetting(null, it.key, it.gesture, it.action)),
]

test('the site shows what each key does on the TV, what it may be given, and writes the file of the TV', () => {
  expect(told.version).toBe(1)
  for (const { name, file, cells } of told.cases) {
    const settings = settingsOf(file)
    const remote = new Remote(settings)
    for (const { context, key, gesture, action, protected: isProtected, choices } of cells) {
      const cell = remote.cell(context, key, gesture)
      const where = `${name}: ${context} ${key} ${gesture}`
      expect([cell.action ?? null, cell.isProtected], where).toEqual([action, isProtected])
      if (choices) expect(cell.choices.map((it) => it ?? null), where).toEqual(choices)
    }
    expect(JSON.parse(remoteFile(settings)), name).toEqual(file)
  }
})

test('what the guard keeps is refused, and so is a name the TV does not know', () => {
  for (const { context, key, gesture, action } of told.refused) expect(() => new Remote([new RemoteSetting(context, key, gesture, action)])).toThrow()
  expect(() => new Remote([new RemoteSetting('live', 183, 'SHORT', 'DANCE')])).toThrow()
  expect(() => new Remote([new RemoteSetting('kitchen', 183, 'SHORT', 'GUIDE')])).toThrow()
  expect(() => new Remote([]).cell('live', 183, 'TRIPLE')).toThrow()
})

test('the screens keep the names that the files hold', () => {
  expect(remoteScreens().map(({ id, parent, isThere }) => [id, parent ?? null, isThere])).toEqual([
    ['live', null, true], ['live.overlay', 'live', true], ['live.channels', null, true], ['guide', null, true], ['browse', null, true],
    ['vod.browse', 'browse', false], ['vod.player', null, true], ['multiview', null, false], ['settings', null, true], ['live.timeshift', 'vod.player', false],
  ])
})

const file = (its: Partial<RemoteFile> & Record<string, unknown> = {}) => JSON.stringify({ format: 1, overrides: [], global: [], ...its })
const green = { context: 'live', key: 184, gesture: 'SHORT', action: 'GUIDE' }
const plain = (settings: RemoteSetting[]) => settings.map(({ context, key, gesture, action }) => ({ context: context ?? null, key, gesture, action }))
const read = (text: string) => readRemote(text, 'chosen')
const refusal = (text: string) => {
  const its = read(text)
  return 'refused' in its ? its.refused : null
}

test('a file that was chosen is read as the TV reads one', () => {
  for (const { file: its } of told.cases) {
    const found = read(JSON.stringify(its))
    expect('settings' in found && JSON.parse(remoteFile(found.settings))).toEqual(its)
  }
  // One that comes with the app, and the names of former versions.
  const found = read(file({ profile: 'a', toSurvey: ['b'], overrides: [green], global: [{ key: 183, gesture: 'LONG', action: 'NEXT_COUNTRY' }] }))
  expect('settings' in found && plain(found.settings)).toEqual([green, { context: null, key: 183, gesture: 'LONG', action: 'NEXT_GROUP' }])
  expect(read('{"format":1}')).toEqual({ settings: [], leftOut: [] })
})

test('a file is refused for what the TV refuses it for', () => {
  for (const text of ['', 'not a file', '[]', 'null', '{}', file({ of_later: 1 }), file({ overrides: {} as never }), file({ overrides: [{ ...green, key: '184' as never }] }), file({ overrides: [{ ...green, key: 1.5 }] }), file({ overrides: [{ ...green, more: 1 } as never] }), file({ global: [{ gesture: 'SHORT', action: 'GUIDE' } as never] })])
    expect(refusal(text), text).toEqual({ why: 'unreadable' })
  expect(refusal(file({ format: 2 as never, of_later: 1 }))).toEqual({ why: 'format', format: 2 })
  expect(refusal(file({ overrides: [{ ...green, action: 'DANCE' }] }))).toEqual({ why: 'name', name: 'DANCE' })
  expect(refusal(file({ overrides: [{ ...green, context: 'kitchen' }] }))).toEqual({ why: 'name', name: 'kitchen' })
  expect(refusal(file({ global: [{ key: 184, gesture: 'TRIPLE', action: 'GUIDE' }] }))).toEqual({ why: 'name', name: 'TRIPLE' })
  expect(refusal(file({ overrides: [green, { ...green, action: 'SEARCH' }] }))).toMatchObject({ why: 'twice', setting: { context: 'live', key: 184 } })
})

test('a file that changes a key that keeps its role is refused, and says which one', () => {
  const kept = { context: 'guide', key: 23, gesture: 'SHORT', action: 'SEARCH' }
  expect(refusal(file({ overrides: [green, kept] }))).toMatchObject({ why: 'kept', setting: kept })
  // But for a long Back, which files of before it was the way out hold: it is left out alone.
  const back = { context: 'live', key: 4, gesture: 'LONG', action: 'EXIT' }
  const found = read(file({ overrides: [green, back] }))
  expect('settings' in found && [plain(found.settings), plain(found.leftOut)]).toEqual([[green], [back]])
  // What a device holds is read without it, as there.
  const held = readRemote(file({ overrides: [green, kept] }), 'held')
  expect('settings' in held && [plain(held.settings), plain(held.leftOut)]).toEqual([[green], [kept]])
})

test('a file of more than 64 KiB is refused, whatever its letters take', () => {
  const start = file({ profile: '' })
  const of = (bytes: number, letter = 'x') => file({ profile: letter.repeat((bytes - start.length) / new TextEncoder().encode(letter).length) })
  expect(refusal(of(64 * 1024))).toBeNull()
  expect(refusal(of(64 * 1024 + 1))).toEqual({ why: 'long' })
  expect(refusal(of(64 * 1024 + 2, 'é'))).toEqual({ why: 'long' })
})

test('one key is set or given back, the others staying as they are', () => {
  const settings = [new RemoteSetting('live', 184, 'SHORT', 'GUIDE'), new RemoteSetting(null, 184, 'SHORT', 'SEARCH')]
  const press = { context: 'live', key: 184, gesture: 'SHORT' } as const
  expect(ownAction(settings, press)).toBe('GUIDE')
  expect(ownAction(settings, { ...press, context: null })).toBe('SEARCH')
  expect(ownAction(settings, { ...press, gesture: 'LONG' })).toBeNull()
  expect(plain(withAction(settings, press, 'EXIT'))).toEqual([{ ...green, action: 'SEARCH', context: null }, { ...green, action: 'EXIT' }])
  expect(plain(withAction(settings, press, null))).toEqual([{ ...green, action: 'SEARCH', context: null }])
})

test('the way to the lists is looked for on the keys that every remote has', () => {
  const live = (key: number, action: string, gesture = 'SHORT') => new RemoteSetting('live', key, gesture, action)
  const without = [live(21, 'NONE'), live(22, 'NONE'), live(4, 'NONE')]
  expect(leadsToLists([])).toBe(true)
  // The Guide and Search keys still open them, and a double Back still leaves the channel.
  expect(leadsToLists(without)).toBe(false)
  for (const its of [[], [without[0]!, without[1]!], [...without, live(23, 'GUIDE', 'LONG')], [...without, live(20, 'SEARCH', 'DOUBLE')], [...without, new RemoteSetting(null, 19, 'LONG', 'CHANNEL_LIST')]]) expect(leadsToLists(its)).toBe(true)
  for (const its of [live(184, 'CHANNEL_LIST'), live(23, 'MENU', 'LONG'), new RemoteSetting('guide', 23, 'LONG', 'SEARCH')]) expect(leadsToLists([...without, its])).toBe(false)
})

test('what differs between two remotes is told key by key, whatever the order of their files', () => {
  const [one, other, everywhere] = [new RemoteSetting('live', 184, 'SHORT', 'GUIDE'), new RemoteSetting('guide', 185, 'LONG', 'SEARCH'), new RemoteSetting(null, 183, 'SHORT', 'GUIDE')]
  expect(differencesOf([one, other], [other, one])).toEqual([])
  expect(differencesOf([one, other], [new RemoteSetting('live', 184, 'SHORT', 'EXIT'), everywhere])).toEqual([
    { press: { context: null, key: 183, gesture: 'SHORT' }, before: null, after: 'GUIDE' },
    { press: { context: 'live', key: 184, gesture: 'SHORT' }, before: 'GUIDE', after: 'EXIT' },
    { press: { context: 'guide', key: 185, gesture: 'LONG' }, before: 'SEARCH', after: null },
  ])
})
