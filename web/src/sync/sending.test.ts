// @vitest-environment happy-dom
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { WrongClock } from '../clock.ts'
import { identifierOf, type Identifier } from '../crypto/identifier.ts'
import { noteRemovals, pendingRemovals } from '../removal-store.ts'
import { EntriesNotSent } from './entry-sender.ts'
import { exchange } from './exchange.ts'
import { openStorage, problemOf, revoke, sendChanges, sending } from './sending.ts'
import { StorageRefusal, StorageUnreachable } from './storage.ts'

vi.mock('./exchange.ts', () => ({ exchange: vi.fn() }))
vi.mock('../removal-store.ts', () => ({ noteRemovals: vi.fn(), pendingRemovals: vi.fn() }))
type OpenStorage = NonNullable<Parameters<typeof openStorage>[0]>
const asked = vi.mocked(exchange)
const done = { issue: null, warnings: new Set<never>() }
const [one, other] = [{}, {}] as [OpenStorage, OpenStorage]
const [vault, device] = [1, 2].map((byte) => identifierOf(new Uint8Array(16).fill(byte))) as [Identifier, Identifier]
const pending = vi.mocked(pendingRemovals)

beforeEach(() => {
  vi.useFakeTimers()
  asked.mockReset().mockResolvedValue(done)
  pending.mockReset().mockResolvedValue(new Set())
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

test('a snapshot that the storage could not take is tried again, and nothing is said to be wrong meanwhile', async () => {
  asked.mockResolvedValueOnce({ issue: null, warnings: new Set(), retryIn: 5_000 })
  await openStorage(one)
  expect(sending.value.problem).toBeNull()
  await vi.advanceTimersByTimeAsync(4_900)
  expect(asked).toHaveBeenCalledTimes(1)
  await vi.advanceTimersByTimeAsync(700)
  expect(asked).toHaveBeenCalledTimes(2)
  await vi.advanceTimersByTimeAsync(300_000)
  expect(asked).toHaveBeenCalledTimes(2)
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

test('a removal is kept before anything is asked of the storage, and is not asked for when it cannot be kept', async () => {
  await openStorage(one)
  asked.mockClear()
  const noted = vi.mocked(noteRemovals)
  noted.mockImplementationOnce(async () => {
    expect(asked).not.toHaveBeenCalled()
    return [device]
  })
  await revoke(vault, [device])
  expect(noted).toHaveBeenCalledWith(vault, [device])
  expect(asked).toHaveBeenCalledTimes(1)
  noted.mockRejectedValueOnce(new Error('this browser is of another vault'))
  await expect(revoke(vault, [device])).rejects.toThrow('another vault')
  expect(asked).toHaveBeenCalledTimes(1)
})

test('a device that is taken out is refused by the storage at once, whatever is under way, and only by that of its vault', async () => {
  const dropDevice = vi.fn(async () => {})
  vi.mocked(noteRemovals).mockResolvedValue([device])
  let end = () => {}
  asked.mockImplementationOnce(() => new Promise((resolve) => (end = () => resolve(done))))
  const first = openStorage({ vault, dropDevice } as unknown as OpenStorage)
  const revoked = revoke(vault, [device])
  await vi.advanceTimersByTimeAsync(0)
  expect(dropDevice).toHaveBeenCalledExactlyOnceWith(device)
  end()
  await Promise.all([first, revoked])
  expect(asked).toHaveBeenCalledTimes(2)
  // What the storage says of it is no matter: the exchange asks again.
  dropDevice.mockRejectedValueOnce(new StorageUnreachable())
  await revoke(vault, [device])
  expect(asked).toHaveBeenCalledTimes(3)
  await openStorage({ vault: device, dropDevice } as unknown as OpenStorage)
  await revoke(vault, [device])
  expect(dropDevice).toHaveBeenCalledTimes(2)
})

test('as long as a device is to be taken out, a sending that failed is made again, later and later, whatever stopped it', async () => {
  pending.mockResolvedValue(new Set([device]))
  asked.mockRejectedValueOnce(new EntriesNotSent('tries')).mockRejectedValueOnce(new StorageRefusal(413, 'quota_exceeded')).mockResolvedValueOnce({ issue: { kind: 'unreadable' } as never, warnings: new Set() })
  await openStorage(one)
  expect(asked).toHaveBeenCalledTimes(1)
  for (const [millis, times] of [[2_600, 2], [5_100, 3], [10_100, 4]] as const) {
    await vi.advanceTimersByTimeAsync(millis)
    expect(asked).toHaveBeenCalledTimes(times)
  }
  await vi.advanceTimersByTimeAsync(600_000)
  expect(asked).toHaveBeenCalledTimes(4)
  // This browser has no place any more: another device alone can do it.
  asked.mockRejectedValue(new StorageRefusal(401, 'token_invalid'))
  await sendChanges()
  await vi.advanceTimersByTimeAsync(600_000)
  expect(asked).toHaveBeenCalledTimes(5)
})
