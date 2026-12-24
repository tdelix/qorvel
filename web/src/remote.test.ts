// The remotes of spec/sync/remote-v1.json: the site is to show what the TV does with them, and to write the files that the TV reads.
// The app's own tests read the same file.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect, test } from 'vitest'
import { remoteFile, type RemoteFile } from './remote.ts'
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
