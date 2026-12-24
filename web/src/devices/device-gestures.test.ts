import { expect, test, vi } from 'vitest'
import type { Change } from '../changes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { emptyOverlay, FieldWrite, type Gestures } from '../shared/shared.mjs'
import { chooseOn } from './device-gestures.ts'
import { DeviceSettings } from './device-settings.ts'

const tv = '1'.repeat(32) as Identifier
const card = JSON.stringify({ screen_margin: { from: 0, to: 5 } })
const field = (record: string, name: string, value: string | number | null): Change => ({ record, field: name, value })

/** A vault with an adult, P, and a child, C, whose television has `kept` of its own. */
function here(kept: Record<string, string | number> = {}, opened = 'P') {
  let time = 1
  const write = (record: string, fields: Record<string, string | number>) => Object.entries(fields).map(([name, value]) => new FieldWrite(record, name, value, `${String(time++).padStart(15, '0')}:0000000000:${tv}`))
  const own = Object.fromEntries(Object.entries(kept).map(([key, value]) => [`own/${key}`, value]))
  const state = emptyOverlay().mergedWith(
    [
      ...write('profile/P', { name: 'Fictive', created_at: 1, accent: '#102030' }),
      ...write('profile/C', { name: 'Fictive child', created_at: 2, is_child: 1 }),
      ...write(`device/${tv}`, { 'about/settings': card, ...own }),
    ],
    [],
  )
  return { settings: new DeviceSettings(state, opened), device: tv, profile: 'P' }
}

const shared = { changes: [field('profile/P', 'said by the app', 1)], undo: [field('profile/P', 'said by the app', null)] }
const gestures = () => ({ choose: vi.fn<Gestures['choose']>(() => shared) })

test('a value that the device follows is chosen for the whole profile, one that it keeps for it alone', () => {
  const its = gestures()
  expect(chooseOn(here(), { accent: '#ffffff' }, its)).toEqual(shared)
  expect(its.choose.mock.calls[0]![0].map(({ key, value }) => [key, value])).toEqual([['accent', '#ffffff']])

  const none = gestures()
  const name = 'own/profile/P/accent'
  expect(chooseOn(here({ 'profile/P/accent': '#5b7cfa' }), { accent: '#ffffff' }, none)).toEqual({ changes: [field(`device/${tv}`, name, '#ffffff')], undo: [field(`device/${tv}`, name, '#5b7cfa')] })
  expect(none.choose).not.toHaveBeenCalled()
})

test('several at once go each where it is, in one gesture', () => {
  const edit = chooseOn(here({ 'profile/P/background': 'slate' }), { accent: null, background: null }, gestures())
  expect(edit).toEqual({ changes: [field(`device/${tv}`, 'own/profile/P/background', ''), ...shared.changes], undo: [field(`device/${tv}`, 'own/profile/P/background', 'slate'), ...shared.undo] })
})

test('all of them or none', () => {
  const its = gestures()
  expect(chooseOn(here(), { accent: '#102030' }, its), 'it is so already').toBeNull()
  expect(chooseOn(here({ 'profile/P/accent': '#5b7cfa' }), { accent: 'red', background: 'slate' }, its), 'no device has it').toBeNull()
  expect(chooseOn(here(), { name: 'Other' }, its), 'no setting that a device may keep').toBeNull()
  expect(chooseOn(here({}, 'C'), { accent: '#ffffff' }, its), 'nor from the profile of a child').toBeNull()
  expect(its.choose).not.toHaveBeenCalled()
  its.choose.mockReturnValue(null)
  expect(chooseOn(here({ 'profile/P/background': 'slate' }), { accent: null, background: null }, its)).toBeNull()
})
