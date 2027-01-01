import { afterEach, expect, test, vi } from 'vitest'
import { emptyOverlay, FieldWrite, SetAddition, type Overlay } from '../shared/shared.mjs'
import { hashOfPin, isPin, isRightPin, keptPin, readPin } from './pin.ts'
import { detailOf, detailsOf } from './profile-detail.ts'
import { created, deleted, isLastAdult, renamed, withCap, withPin } from './profile-gestures.ts'

const clock = (time: number) => `${String(time).padStart(15, '0')}:0000000000:tv`
type Fields = Record<string, string | number | null>
const said = (id: string, fields: Fields, time = 10) => Object.entries(fields).map(([field, value]) => new FieldWrite(`profile/${id}`, field, value, clock(time)))
const pin = { hash: 'ab'.repeat(32), salt: 'cd'.repeat(16) }
const withThem = (...of: [string, Fields][]) => emptyOverlay().mergedWith(of.flatMap(([id, fields], at) => said(id, { created_at: at + 1, ...fields })), [])
const household = withThem(['P', { name: 'Parents', is_child: 0 }], ['Q', { name: 'Autre', is_child: 0, pin_hash: pin.hash, pin_salt: pin.salt, rating_cap: 12 }], ['K', { name: 'Petit', is_child: 1, pin_hash: pin.hash, pin_salt: pin.salt }])
const shown = (id: string, state: Overlay = household) => detailOf(state, id)!
const gone = (id: string, state: Overlay = household) => state.mergedWith([], [new SetAddition('deleted_profiles', id, clock(20), null)])

afterEach(() => void vi.useRealTimers())

test('a PIN is 4 to 8 digits, kept under a salt of its own, and half of what is kept is none', async () => {
  expect(['1234', '00000000', '123', '123456789', '12a4', '１２３４', ' 1234'].map(isPin)).toEqual([true, true, false, false, false, false, false])
  const [one, other] = [await keptPin('0042'), await keptPin('0042')]
  expect(one.salt).toMatch(/^[0-9a-f]{32}$/)
  expect(one).not.toEqual(other)
  expect(await Promise.all([isRightPin('0042', one), isRightPin('0042', other), isRightPin('0043', one)])).toEqual([true, true, false])
  expect(await hashOfPin('0042', new Uint8Array(16), 1)).toHaveLength(32)
  for (const [hash, salt] of [[pin.hash, null], [null, pin.salt], [pin.hash, 'abc'], ['AB', pin.salt], ['', ''], [1, 2]]) expect(readPin(hash, salt)).toBeNull()
})

test('the profiles are told as the app has them', () => {
  expect(detailsOf(household)).toEqual([
    { id: 'P', name: 'Parents', isChild: false, pin: null, cap: null },
    { id: 'Q', name: 'Autre', isChild: false, pin, cap: 12 },
    { id: 'K', name: 'Petit', isChild: true, pin, cap: null },
  ])
})

test('a new profile has every field, and a date of its own', () => {
  vi.useFakeTimers({ now: 2 })
  const changes = created(household, 'N', { name: 'Neuf', isChild: true, pin })
  expect(changes.every((change) => 'record' in change && change.record === 'profile/N')).toBe(true)
  expect(Object.fromEntries(changes.map((change) => ('field' in change ? [change.field, change.value] : [])))).toEqual({
    name: 'Neuf', is_child: 1, pin_hash: pin.hash, pin_salt: pin.salt, rating_cap: null, ui_language: null, audio_languages: null, subtitle_languages: null, accent: null, background: null, created_at: 4,
  })
})

test('one thing is written at a time, and what takes it back', () => {
  expect(renamed(household, shown('P'), 'Nous')).toEqual({ changes: [{ record: 'profile/P', field: 'name', value: 'Nous' }], undo: [{ record: 'profile/P', field: 'name', value: 'Parents' }] })
  expect(withPin(household, shown('P'), pin)).toEqual({
    changes: [{ record: 'profile/P', field: 'pin_hash', value: pin.hash }, { record: 'profile/P', field: 'pin_salt', value: pin.salt }],
    undo: [{ record: 'profile/P', field: 'pin_hash', value: null }, { record: 'profile/P', field: 'pin_salt', value: null }],
  })
  expect(withCap(household, shown('Q'), 6)).toEqual({ changes: [{ record: 'profile/Q', field: 'rating_cap', value: 6 }], undo: [{ record: 'profile/Q', field: 'rating_cap', value: 12 }] })
})

test('what another device changed of the same thing meanwhile stays, and what it changed of another does not matter', () => {
  const other = { hash: 'ef'.repeat(32), salt: pin.salt }
  const now = household.mergedWith([...said('P', { name: 'Eux' }, 20), ...said('Q', { rating_cap: 16, pin_hash: other.hash }, 20)], [])
  const [parents, second] = [shown('P'), shown('Q')]
  expect(renamed(now, parents, 'Nous')).toBe('changed')
  expect(withCap(now, second, null)).toBe('changed')
  expect(withPin(now, second, pin)).toBe('changed')
  expect(withPin(now, parents, pin)).toMatchObject({ changes: [{ field: 'pin_hash' }, { field: 'pin_salt' }] })
  for (const made of [renamed(gone('P'), parents, 'Nous'), withPin(gone('P'), parents, pin), withCap(gone('P'), parents, 6)]) expect(made).toBe('gone')
})

test('a PIN stays as long as something needs it', () => {
  expect(withPin(household, shown('K'), null)).toBe('ofChild')
  expect(withPin(household, shown('Q'), null)).toBe('capped')
  expect(withCap(household, shown('P'), 6)).toBe('noPin')
  const free = household.mergedWith(said('Q', { rating_cap: null }, 20), [])
  expect(withPin(free, shown('Q', free), null)).toMatchObject({ changes: [{ value: null }, { value: null }] })
  // Without a PIN, which another device took away meanwhile, a limit may go still.
  const bare = household.mergedWith(said('Q', { pin_hash: null, pin_salt: null }, 20), [])
  expect(withCap(bare, shown('Q'), null)).toMatchObject({ changes: [{ value: null }] })
})

test('the last profile of an adult stays, whatever goes meanwhile', () => {
  expect(deleted(household, 'P')).toEqual([{ record: 'deleted_profiles', element: 'P', isIn: true }])
  expect(deleted(household, 'K')).toEqual([{ record: 'deleted_profiles', element: 'K', isIn: true }])
  const alone = gone('Q')
  expect([isLastAdult(alone, 'P'), isLastAdult(alone, 'K'), isLastAdult(household, 'P')]).toEqual([true, false, false])
  expect(deleted(alone, 'P')).toBe('last')
  expect(deleted(alone, 'Q')).toBe('gone')
})
