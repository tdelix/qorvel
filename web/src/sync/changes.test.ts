import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { ascii } from '../crypto/bytes.ts'
import { identifierOf } from '../crypto/identifier.ts'
import { Secret } from '../crypto/secret.ts'
import { pace } from './storage-pace.ts'
import { VaultStorage } from './vault-storage.ts'

type Stream = { at: number; init: RequestInit; path: string; write(text: string): void; end(): void }
let streams: Stream[]
let refusals: (Response | Error | null)[]
/** How long the storage takes to refuse. */
let slowness: number
let start: number
let heard: number
let page: EventTarget & { visibilityState: string }
let leaving: AbortController

beforeEach(() => {
  vi.useFakeTimers()
  pace.forget()
  vi.spyOn(Math, 'random').mockReturnValue(0)
  streams = []
  refusals = []
  slowness = 0
  heard = 0
  start = Date.now()
  leaving = new AbortController()
  page = Object.assign(new EventTarget(), { visibilityState: 'visible' })
  vi.stubGlobal('document', page)
  vi.stubGlobal('fetch', async (path: string, init: RequestInit) => {
    let controller!: ReadableStreamDefaultController<Uint8Array>
    const body = new ReadableStream<Uint8Array>({ start: (given) => void (controller = given) })
    init.signal!.addEventListener('abort', () => {
      try {
        controller.error(init.signal!.reason)
      } catch {
        // It had ended.
      }
    })
    streams.push({ at: Date.now() - start, init, path, write: (text) => controller.enqueue(ascii(text)), end: () => controller.close() })
    const refusal = refusals.shift()
    if (refusal && slowness) await new Promise((resolve) => setTimeout(resolve, slowness))
    if (refusal instanceof Error) throw refusal
    return refusal ?? new Response(body)
  })
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

const after = (millis: number) => vi.advanceTimersByTimeAsync(millis)
const vault = identifierOf(new Uint8Array(16).fill(8))
const begin = async () => {
  const ended = new VaultStorage(vault, new Secret(new Uint8Array(32).fill(9))).listen(() => heard++, leaving.signal).catch((error: unknown) => error)
  await after(0)
  return ended
}
/** `listen` never ends by itself: what it ended with is looked at apart. */
const listening = () => {
  const state = { end: undefined as unknown }
  void begin().then((error) => (state.end = error))
  return state
}
const show = (visibilityState: string) => {
  page.visibilityState = visibilityState
  page.dispatchEvent(new Event('visibilitychange'))
}

test('each change is told once, wherever the stream is cut into pieces, and so is the opening', async () => {
  listening()
  await after(0)
  expect(streams[0]!.path).toBe(`/api/v1/vaults/${vault}/changes`)
  expect(streams[0]!.init.headers).toHaveProperty('Authorization')
  expect(heard).toBe(1)
  for (const letter of 'event: entries\ndata: {}\n\n') streams[0]!.write(letter)
  await after(0)
  expect(heard).toBe(2)
  streams[0]!.write('event: snapshot\r\ndata: {}\r\n\r\n: still here\n\nevent: keyring\ndata: {}\n\n')
  await after(0)
  expect(heard).toBe(4)
  // Not a change: a comment, an event of a later version, the beginning of one.
  streams[0]!.write(': still here\n\nevent: other\ndata: {}\n\nevent: entries\n')
  await after(0)
  expect(heard).toBe(4)
  expect(streams).toHaveLength(1)
})

test('a storage that is down is asked again after 2 s, then twice as long each time, and as at first once a stream lasted', async () => {
  refusals = Array.from({ length: 8 }, () => new TypeError('down'))
  listening()
  await after(366_000)
  expect(streams.slice(1).map(({ at }, index) => at - streams[index]!.at)).toEqual([2000, 4000, 8000, 16_000, 32_000, 64_000, 120_000, 120_000])
  for (let times = 0; times < 3; times++) {
    const count = streams.length
    // The first one has to last longer than the wait that led to it.
    for (let minutes = 0; minutes < 5; minutes++) {
      await after(60_000)
      streams.at(-1)!.write(': still here\n\n')
    }
    streams.at(-1)!.end()
    await after(1999)
    expect(streams).toHaveLength(count)
    await after(1)
    expect(streams).toHaveLength(count + 1)
  }
  expect(heard).toBe(4)
})

test('a storage that is long to fail is no better than one that fails at once', async () => {
  slowness = 20_000
  refusals = Array.from({ length: 4 }, () => new TypeError('down'))
  listening()
  await after(110_000)
  expect(streams.map(({ at }) => at)).toEqual([0, 22_000, 46_000, 74_000, 110_000])
})

test('a token given back is said to be so, not taken for a storage that is down', async () => {
  const token = new Secret(new Uint8Array(32).fill(9))
  token.close()
  const storage = new VaultStorage(vault, token)
  await expect(storage.listen(() => heard++, leaving.signal)).rejects.not.toHaveProperty('name', 'StorageUnreachable')
  await expect(storage.keyring()).rejects.not.toHaveProperty('name', 'StorageUnreachable')
  expect(streams).toHaveLength(0)
})

test('a stream cut as soon as it opens is no better than a storage that is down', async () => {
  listening()
  for (const wait of [2000, 4000, 8000]) {
    await after(0)
    const count = streams.length
    streams.at(-1)!.end()
    await after(wait - 1)
    expect(streams).toHaveLength(count)
    await after(1)
    expect(streams).toHaveLength(count + 1)
  }
})

test('a stream that is silent for 70 s is gone, one that only says it is there is not', async () => {
  listening()
  await after(0)
  for (let times = 0; times < 5; times++) {
    await after(60_000)
    streams[0]!.write(': still here\n\n')
    await after(0)
  }
  await after(69_999)
  expect(streams[0]!.init.signal!.aborted).toBe(false)
  await after(1)
  expect(streams[0]!.init.signal!.aborted).toBe(true)
  await after(2000)
  expect(streams).toHaveLength(2)
  expect(heard).toBe(2)
})

test('a storage that is overloaded is asked again when it says, and any other refusal ends it', async () => {
  refusals = [new Response(null, { status: 429, headers: { 'Retry-After': '30' } }), new Response(null, { status: 503 }), new Response('{"code":"token_invalid"}', { status: 401 })]
  const state = listening()
  await after(60_000)
  expect(streams.map(({ at }) => at)).toEqual([0, 30_000, 34_000])
  expect(state.end).toMatchObject({ status: 401, code: 'token_invalid' })
  expect(heard).toBe(0)
  expect(vi.getTimerCount()).toBe(0)
})

test('nothing is open while nobody sees the page, and what was missed is told when someone does', async () => {
  listening()
  await after(10_000)
  show('hidden')
  await after(600_000)
  expect(streams).toHaveLength(1)
  expect(streams[0]!.init.signal!.aborted).toBe(true)
  show('visible')
  await after(0)
  expect(streams).toHaveLength(2)
  expect(heard).toBe(2)
  // Coming and going does not open one each time.
  for (let turns = 0; turns < 5; turns++) ['hidden', 'visible'].forEach(show)
  await after(1999)
  expect(streams).toHaveLength(2)
  await after(1)
  expect(streams).toHaveLength(3)
})

test('whoever leaves closes the stream, or stops the wait for the next one', async () => {
  for (const isWaiting of [false, true]) {
    streams.length = 0
    leaving = new AbortController()
    const state = listening()
    await after(0)
    if (isWaiting) streams[0]!.end()
    await after(100)
    leaving.abort()
    await after(0)
    expect(state.end).toBe(leaving.signal.reason)
    expect(streams[0]!.init.signal!.aborted).toBe(true)
    expect(vi.getTimerCount()).toBe(0)
    await after(600_000)
    expect(streams).toHaveLength(1)
  }
})

test('a line without end is not kept in memory', async () => {
  listening()
  await after(0)
  streams[0]!.write('x'.repeat(2000))
  await after(0)
  expect(streams[0]!.init.signal!.aborted).toBe(true)
})
