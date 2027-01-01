// @vitest-environment happy-dom
import { beforeEach, expect, test, vi } from 'vitest'
import { countTry, forgetTries, takeTryBack, waitAfter, waitLeft } from './tries.ts'

const minute = 60_000
beforeEach(() => forgetTries())

test('five wrong tries cost a minute, then each one twice as long, up to an hour, as in the app', () => {
  expect([1, 4, 5, 6, 7, 10, 11, 12, 40, 5_000].map((wrong) => waitAfter(wrong) / minute)).toEqual([0, 0, 1, 2, 4, 32, 60, 60, 60, 60])
})

test('the tries and their wait are kept for the next visit, until one is right', () => {
  for (const wait of [0, 0, 0, 0, minute]) expect(countTry(1_000)).toBe(wait)
  expect(JSON.parse(localStorage.getItem('qorvel.pin')!)).toEqual({ wrong: 5, until: 1_000 + minute, at: 1_000 })
  expect([1_000, 31_000, 1_000 + minute].map((now) => waitLeft(now))).toEqual([minute, minute / 2, 0])
  expect(countTry(1_000 + minute)).toBe(2 * minute)
  forgetTries()
  expect(waitLeft(1_000 + minute)).toBe(0)
  expect(localStorage.length).toBe(0)
  expect(countTry(0)).toBe(0)
})

test('a clock that is set back makes the wait start again, and no longer', () => {
  for (let tries = 0; tries < 5; tries++) countTry(1_000 * minute)
  expect(waitLeft(0)).toBe(minute)
  expect(waitLeft(minute / 2)).toBe(minute / 2)
  expect(waitLeft(minute)).toBe(0)
})

test('without a place to keep them, they are counted as long as the page is there; and what is no count of this site is none', () => {
  const refused = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
    throw new Error('refused')
  })
  for (let tries = 0; tries < 5; tries++) countTry(0)
  expect(waitLeft(0)).toBe(minute)
  refused.mockRestore()
  forgetTries()
  for (const kept of ['{', '7', 'null', '{"wrong":-1,"until":null}', '{"wrong":9,"until":"x"}']) {
    localStorage.setItem('qorvel.pin', kept)
    expect(waitLeft(0), kept).toBe(0)
    expect(countTry(0), kept).toBe(0)
    forgetTries()
  }
})

test('a right one that is no answer to those before it is not counted, and leaves them', () => {
  for (let tries = 0; tries < 4; tries++) countTry(0)
  countTry(0)
  takeTryBack()
  expect(waitLeft(0)).toBe(0)
  expect(countTry(0)).toBe(minute)
})

const day = 24 * 60 * minute
const fail = (times: number, now: number) => {
  for (let tries = 0; tries < times; tries++) countTry(now)
}

test('a day without a wrong one, and those before it are forgotten', () => {
  fail(4, 0)
  expect(waitLeft(day - 1)).toBe(0)
  expect(countTry(day - 1)).toBe(minute)
  // It is a day since the last one, not since the first one.
  expect(countTry(2 * day - 2)).toBe(2 * minute)
  expect(countTry(3 * day - 2)).toBe(0)
  expect(JSON.parse(localStorage.getItem('qorvel.pin')!)).toMatchObject({ wrong: 1 })
  expect(waitLeft(4 * day)).toBe(0)
  expect(localStorage.length).toBe(0)
})

test('a right one that says nothing of those before it does not put off the day they are forgotten', () => {
  fail(4, 0)
  countTry(day / 2)
  takeTryBack()
  expect(countTry(day)).toBe(0)
  fail(3, day)
  // Before that day, they still count.
  countTry(day + 1)
  takeTryBack()
  expect(countTry(2 * day - 1)).toBe(minute)
})

test('a clock that is set back does not keep them for longer than a day, and those kept without their time last one from there', () => {
  fail(4, 1_000 * day)
  expect(waitLeft(0)).toBe(0)
  expect(countTry(day)).toBe(0)
  localStorage.setItem('qorvel.pin', JSON.stringify({ wrong: 7, until: null }))
  expect(waitLeft(5 * day)).toBe(0)
  expect(countTry(6 * day - 1)).toBe(8 * minute)
  localStorage.setItem('qorvel.pin', JSON.stringify({ wrong: 7, until: null }))
  waitLeft(5 * day)
  expect(countTry(6 * day)).toBe(0)
})

test('each profile that is asked for alone has its own count, and several together have another', () => {
  for (let tries = 0; tries < 5; tries++) countTry(0, 'A')
  expect([waitLeft(0, 'A'), waitLeft(0, 'B'), waitLeft(0)]).toEqual([minute, 0, 0])
  countTry(0)
  forgetTries()
  expect(waitLeft(0, 'A')).toBe(minute)
  forgetTries('A')
  expect(waitLeft(0, 'A')).toBe(0)
  expect(localStorage.length).toBe(0)
})
