import { expect, test } from 'vitest'
import { JsonNumber } from '../crypto/signed-json.ts'
import { emptyOverlay, FieldWrite, SetAddition } from '../shared/shared.mjs'
import { member } from '../../tests/crypto/household.ts'
import { nameInClocks } from '../clock.ts'
import { lastClockOf, laterNews, newsOf } from './last-news.ts'

const [tv, phone] = [member('1').id, member('2').id]
const clock = (time: number, device = tv) => `${String(time).padStart(15, '0')}:0000000000:${nameInClocks(device)}`
const field = (time: number, device = tv) => ({ record: `r${time}`, field: 'name', value: 'x', clock: clock(time, device) })
const entry = (records: unknown[], author = tv) => ({ author, records })

test('an entry is as old as the latest change that its author says it made', () => {
  expect(laterNews(new Map(), [entry([field(5), field(9), field(7)])])).toEqual(new Map([[tv, 9]]))
  // What it repeats of another device says nothing of itself.
  expect(laterNews(new Map(), [entry([field(5), field(90, phone)])])).toEqual(new Map([[tv, 5]]))
  expect(laterNews(new Map(), [entry([{ record: 'favorites/P', element: 'a', tag: clock(3, phone), removedAt: new JsonNumber('12') }])])).toEqual(new Map([[tv, 12]]))
})

test('it never goes back, and an entry without a date tells nothing', () => {
  const before = new Map([[tv, 20]])
  expect(laterNews(before, [entry([field(5)]), entry([], phone), entry(['?'], phone)])).toEqual(before)
  expect(laterNews(before, [entry([field(30)]), entry([field(8, phone)], phone)])).toEqual(new Map([[tv, 30], [phone, 8]]))
})

test('the state tells of a device that a snapshot stood for', () => {
  const state = emptyOverlay().mergedWith([new FieldWrite('a', 'name', 'x', clock(4)), new FieldWrite('b', 'name', null, clock(6))], [new SetAddition('favorites/P', 'a', clock(8), 9)])
  expect(lastClockOf(state)).toEqual(new Map([[tv, 8]]))
})

test('the latest of what was read and of what the state still has is told, and nothing of what is yet to be read', () => {
  const state = emptyOverlay().mergedWith([new FieldWrite('a', 'name', 'x', clock(4)), new FieldWrite('b', 'name', 'x', clock(6, phone))], [])
  expect(newsOf(new Map([[tv, 9], [phone, 2]]), state)).toEqual(new Map([[tv, 9], [phone, 6]]))
  expect(newsOf(null, state).size).toBe(0)
})
