import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { ascii } from '../crypto/bytes.ts'
import { identifierOf } from '../crypto/identifier.ts'
import { Secret } from '../crypto/secret.ts'
import { askUntil, mayPass } from './ask-until.ts'
import { Mailbox } from './mailbox.ts'
import { recoveryStorage } from './recovery-storage.ts'
import { openStorage, problemOf, sendChanges, sending } from './sending.ts'
import { pace } from './storage-pace.ts'
import { ask, ForeignAnswer, StorageRefusal } from './storage.ts'
import { VaultStorage } from './vault-storage.ts'

const vault = identifierOf(new Uint8Array(16).fill(8))
const token = () => new Secret(new Uint8Array(32).fill(9))
const minute = 60_000
const page = (status: number) => new Response('<html><body>openresty</body></html>', { status, headers: { 'Content-Type': 'text/html' } })
let answer: () => Response
let asked: number[]
let start: number

vi.mock('../removal-store.ts', () => ({ noteRemovals: vi.fn(), pendingRemovals: async () => new Set() }))
/** What an exchange asks first. */
vi.mock('./exchange.ts', () => ({ exchange: async (storage: VaultStorage) => (await storage.keyring(), { issue: null, warnings: new Set() }) }))

beforeEach(() => {
  vi.useFakeTimers()
  pace.forget()
  vi.spyOn(Math, 'random').mockReturnValue(0)
  asked = []
  start = Date.now()
  answer = () => page(403)
  vi.stubGlobal('document', Object.assign(new EventTarget(), { visibilityState: 'visible' }))
  const network = new EventTarget()
  vi.stubGlobal('addEventListener', network.addEventListener.bind(network))
  vi.stubGlobal('removeEventListener', network.removeEventListener.bind(network))
  vi.stubGlobal('dispatchEvent', network.dispatchEvent.bind(network))
  vi.stubGlobal('fetch', async () => {
    asked.push(Date.now() - start)
    return answer()
  })
})
afterEach(async () => {
  await openStorage(null)
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

const get = () => ask({ method: 'GET', path: '/recovery', expected: [200] })
const failure = (promise: Promise<unknown>) => promise.then(() => null, (error: unknown) => error)
const assertNeverMoreThanFive = () => asked.forEach((from) => expect(asked.filter((at) => at >= from && at < from + 10 * minute).length).toBeLessThanOrEqual(5))

test('what a proxy, a sign-in page or another site answers is told from what the storage says', async () => {
  for (const said of [page(403), page(401), page(404), page(409), page(200), new Response(null, { status: 403 }), new Response('sign in', { status: 400 })]) {
    answer = () => said
    const error = await failure(get())
    expect(error).toBeInstanceOf(ForeignAnswer)
    expect(mayPass(error)).toBe(true)
    expect(problemOf(error)).toBe('away')
    await vi.advanceTimersByTimeAsync(15 * minute)
  }
  for (const said of [page(502), page(413), page(429), new Response(null, { status: 404 }), new Response('{"code":"forbidden"}', { status: 403 })]) {
    answer = () => said
    expect(await failure(get())).toBeInstanceOf(StorageRefusal)
  }
})

test('the words are not said to be of no vault by another than the storage, nor a code refused', async () => {
  answer = () => page(401)
  expect(await failure(recoveryStorage.findVault(token()))).toBeInstanceOf(ForeignAnswer)
  expect(await failure(recoveryStorage.changeCode(vault, 1, ascii('next'), token(), ascii('hash')))).toBeInstanceOf(ForeignAnswer)
})

test('it is asked again a quarter of an hour later, whatever changes here meanwhile, and at once on another network', async () => {
  await openStorage(new VaultStorage(vault, token()))
  expect(sending.value.problem).toBe('away')
  for (let gesture = 0; gesture < 14; gesture++) {
    await vi.advanceTimersByTimeAsync(minute)
    await sendChanges()
  }
  expect(asked).toEqual([0])
  await vi.advanceTimersByTimeAsync(2 * minute)
  expect(asked).toHaveLength(2)
  dispatchEvent(new Event('online'))
  await vi.advanceTimersByTimeAsync(0)
  expect(asked).toHaveLength(3)
  for (let times = 0; times < 200; times++) {
    await vi.advanceTimersByTimeAsync(10_000)
    dispatchEvent(new Event('online'))
  }
  assertNeverMoreThanFive()
  answer = () => new Response(ascii('keyring'))
  await vi.advanceTimersByTimeAsync(10 * minute)
  dispatchEvent(new Event('online'))
  await vi.advanceTimersByTimeAsync(0)
  expect(sending.value.problem).toBeNull()
})

test('the changes are not listened to meanwhile, and are at once when the user asks', async () => {
  const leaving = new AbortController()
  let heard = 0
  void new VaultStorage(vault, token()).listen(() => heard++, leaving.signal).catch(() => {})
  await vi.advanceTimersByTimeAsync(14 * minute)
  expect(asked).toHaveLength(1)
  answer = () => new Response(new ReadableStream())
  pace.askAgain()
  await vi.advanceTimersByTimeAsync(0)
  expect(asked).toHaveLength(2)
  expect(heard).toBe(1)
  leaving.abort()
})

test('many asks at once are no more than five refusals', async () => {
  answer = () => new Response(ascii('keyring'))
  await get()
  answer = () => page(403)
  asked = []
  for (let times = 0; times < 60; times++) {
    void Promise.allSettled(Array.from({ length: 8 }, get))
    await vi.advanceTimersByTimeAsync(20_000)
    pace.askAgain()
  }
  assertNeverMoreThanFive()
})

test('whoever joins is told at once, and may try again at once', async () => {
  for (let times = 1; times <= 2; times++) {
    const mailbox = new Mailbox(vault, new AbortController().signal)
    expect(await failure(mailbox.fill('commitment', ascii('one')))).toBeInstanceOf(ForeignAnswer)
    expect(asked).toHaveLength(times)
  }
  pace.askAgain()
  expect(await failure(askUntil(get, new AbortController().signal))).toBeInstanceOf(ForeignAnswer)
  expect(asked).toHaveLength(3)
})
