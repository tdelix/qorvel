// @vitest-environment happy-dom
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { WrongClock } from '../clock.ts'
import { EntriesNotSent } from './entry-sender.ts'
import { exchange } from './exchange.ts'
import { openStorage, problemOf, sendChanges, sending } from './sending.ts'
import { StorageRefusal, StorageUnreachable } from './storage.ts'

vi.mock('./exchange.ts', () => ({ exchange: vi.fn() }))
type OpenStorage = NonNullable<Parameters<typeof openStorage>[0]>
const asked = vi.mocked(exchange)
const done = { issue: null, warnings: new Set<never>() }
const [one, other] = [{}, {}] as [OpenStorage, OpenStorage]

beforeEach(() => {
  vi.useFakeTimers()
  asked.mockReset().mockResolvedValue(done)
})
afterEach(async () => {
  await openStorage(null)
  vi.useRealTimers()
})

test('a storage that is away is asked again later and later, then when it says, until it answers', async () => {
  asked.mockRejectedValue(new StorageUnreachable())
  await openStorage(one)
  expect(sending.value).toMatchObject({ isRunning: false, problem: 'away' })
  await vi.advanceTimersByTimeAsync(1_900)
  expect(asked).toHaveBeenCalledTimes(1)
  await vi.advanceTimersByTimeAsync(700)
  expect(asked).toHaveBeenCalledTimes(2)
  await vi.advanceTimersByTimeAsync(3_000)
  expect(asked).toHaveBeenCalledTimes(2)
  asked.mockRejectedValue(new StorageRefusal(503, null, 60))
  await vi.advanceTimersByTimeAsync(2_100)
  expect(asked).toHaveBeenCalledTimes(3)
  asked.mockResolvedValue(done)
  await vi.advanceTimersByTimeAsync(57_000)
  expect(asked).toHaveBeenCalledTimes(3)
  await vi.advanceTimersByTimeAsync(6_000)
  expect(asked).toHaveBeenCalledTimes(4)
  expect(sending.value.problem).toBeNull()
  await vi.advanceTimersByTimeAsync(600_000)
  expect(asked).toHaveBeenCalledTimes(4)
})

test('nothing is asked by itself of a storage that refuses, nor of one that was closed', async () => {
  asked.mockRejectedValue(new StorageRefusal(413, 'quota_exceeded'))
  await openStorage(one)
  await vi.advanceTimersByTimeAsync(600_000)
  expect(asked).toHaveBeenCalledTimes(1)
  asked.mockRejectedValue(new StorageUnreachable())
  await sendChanges()
  await openStorage(null)
  await vi.advanceTimersByTimeAsync(600_000)
  expect(asked).toHaveBeenCalledTimes(2)
})

test('a page that nobody sees asks nothing by itself', async () => {
  const seen = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden')
  asked.mockRejectedValueOnce(new StorageUnreachable())
  await openStorage(one)
  await vi.advanceTimersByTimeAsync(600_000)
  expect(asked).toHaveBeenCalledTimes(1)
  seen.mockReturnValue('visible')
  document.dispatchEvent(new Event('visibilitychange'))
  await vi.advanceTimersByTimeAsync(1)
  expect(asked).toHaveBeenCalledTimes(2)
  seen.mockRestore()
})

test('what comes of a storage that is not the one any more is no matter', async () => {
  let fail = (_: Error) => {}
  asked.mockImplementationOnce(() => new Promise((_, reject) => (fail = reject)))
  const first = openStorage(one)
  const closed = openStorage(null)
  fail(new Error('secret already wiped'))
  await Promise.all([first, closed])
  expect(sending.value).toMatchObject({ isOpen: false, isRunning: false, problem: null })

  asked.mockImplementationOnce(() => new Promise((_, reject) => (fail = reject)))
  const former = openStorage(one)
  const latter = openStorage(other)
  fail(new Error('secret already wiped'))
  await Promise.all([former, latter])
  expect(asked).toHaveBeenLastCalledWith(other)
  expect(sending.value).toMatchObject({ isOpen: true, isRunning: false, problem: null })
})

test('each reason not to send is told apart, and one that is not known says no more than it knows', () => {
  expect(problemOf(new StorageUnreachable())).toBe('away')
  expect(problemOf(new StorageRefusal(429, 'rate_limited', 5))).toBe('away')
  expect(problemOf(new StorageRefusal(503))).toBe('away')
  expect(problemOf(new StorageRefusal(413, 'quota_exceeded'))).toBe('full')
  expect(problemOf(new StorageRefusal(507, 'storage_full'))).toBe('full')
  // One entry that is too large is no storage that is full.
  expect(problemOf(new StorageRefusal(413, 'too_large'))).toBe('failed')
  expect(problemOf(new WrongClock())).toBe('clock')
  expect(problemOf(new StorageRefusal(401, 'token_invalid'))).toBe('out')
  for (const error of [new StorageRefusal(401), new EntriesNotSent('tries'), new Error('unknown')]) expect(problemOf(error)).toBe('failed')
})

test('a device that was left out is told apart from a keyring that cannot be followed', async () => {
  for (const [kind, problem] of [['leftOut', 'out'], ['wordsNeeded', 'failed']] as const) {
    asked.mockResolvedValueOnce({ issue: { kind, devices: [] }, warnings: new Set() })
    await openStorage(one)
    expect(sending.value.problem).toBe(problem)
  }
})
