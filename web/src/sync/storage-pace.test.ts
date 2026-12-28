import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { ascii } from '../crypto/bytes.ts'
import { identifierOf } from '../crypto/identifier.ts'
import { Secret } from '../crypto/secret.ts'
import { askUntil, mayPass } from './ask-until.ts'
import { Mailbox } from './mailbox.ts'
import { recoveryStorage } from './recovery-storage.ts'
import { openStorage, problemOf, revoke, sendChanges, sending } from './sending.ts'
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

vi.mock('../removal-store.ts', () => ({ noteRemovals: async (_: unknown, devices: unknown) => devices, pendingRemovals: async () => new Set() }))
// There is no disk here.
vi.mock('../refused-store.ts', () => ({ settleAsked: (_: unknown, __: unknown, asking: Promise<void>) => asking }))
/** What an exchange asks first. */
vi.mock('./exchange.ts', () => ({ exchange: async (storage: VaultStorage) => (await storage.keyring(), { issue: null, warnings: new Set() }) }))

/** That of a browser, whose tabs are told of what the others write. */
class FakeLocalStorage {
  [key: string]: unknown
  getItem(key: string): unknown {
    return Object.hasOwn(this, key) ? this[key] : null
  }
  setItem(key: string, value: string): void {
    this[key] = value
    setTimeout(() => dispatchEvent(Object.assign(new Event('storage'), { key })), 1)
  }
  removeItem(key: string): void {
    delete this[key]
    setTimeout(() => dispatchEvent(Object.assign(new Event('storage'), { key })), 1)
  }
}

/** A page that opens, or that is loaded again: nothing of it is in the memory of another. */
async function openPage() {
  vi.resetModules()
  const [{ ask }, { pace }] = await Promise.all([import('./storage.ts'), import('./storage-pace.ts')])
  return { pace, get: () => failure(ask({ method: 'GET', path: '/recovery', expected: [200] })) }
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('localStorage', new FakeLocalStorage())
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
const passes = (millis: number) => vi.advanceTimersByTimeAsync(millis)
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

test('a page that is loaded again, or another tab, leaves it alone as long as the one that was refused', async () => {
  await (await openPage()).get()
  for (let times = 0; times < 14; times++) {
    await passes(minute)
    expect((await (await openPage()).get()) as Error).toMatchObject({ name: 'ForeignAnswer' })
  }
  expect(asked).toEqual([0])
  await passes(minute)
  await (await openPage()).get()
  expect(asked).toHaveLength(2)
})

test('the user who loads the page again and again, and all the tabs on another network, are no more than five refusals', async () => {
  const pages = []
  for (let times = 0; times < 8; times++) pages.push(await openPage())
  for (let times = 0; times < 100; times++) {
    for (const { pace, get } of pages) {
      pace.askAgain()
      void get()
    }
    await passes(20_000)
  }
  assertNeverMoreThanFive()
  expect(asked.length).toBeGreaterThan(10)
})

test('tabs that ask together do so one after the other', async () => {
  let atOnce = 0
  let most = 0
  const answerLater = async () => {
    most = Math.max(most, ++atOnce)
    await new Promise((resolve) => setTimeout(resolve, 300))
    atOnce--
    return page(403)
  }
  const pages = [await openPage(), await openPage(), await openPage(), await openPage()]
  vi.stubGlobal('fetch', answerLater)
  const all = Promise.all(pages.map(({ get }) => get()))
  await passes(5_000)
  await all
  expect(most).toBe(1)
})

test('a clock that is put back or forward does not have it left alone for good', async () => {
  const day = 24 * 60 * minute
  await failure(get())
  vi.setSystemTime(start - day)
  await failure(get())
  await passes(15 * minute)
  answer = () => new Response(ascii('keyring'))
  expect((await get()).status).toBe(200)
  answer = () => page(403)
  vi.setSystemTime(start + 9 * day)
  for (let times = 0; times < 9; times++) {
    pace.askAgain()
    await failure(get())
  }
  vi.setSystemTime(start)
  // From the first look under the clock put right.
  await failure(get())
  await passes(15 * minute)
  answer = () => new Response(ascii('keyring'))
  expect((await get()).status).toBe(200)
})

test('in a browser that keeps nothing, it is so for the page', async () => {
  const refuse = () => {
    throw new DOMException('no', 'SecurityError')
  }
  vi.stubGlobal('localStorage', { getItem: refuse, setItem: refuse, removeItem: refuse })
  await failure(get())
  await failure(get())
  expect(asked).toHaveLength(1)
  for (let times = 0; times < 200; times++) {
    pace.askAgain()
    void failure(get())
    await passes(10_000)
  }
  assertNeverMoreThanFive()
})

test('what the browser asks by itself at each visit is counted once something else answers, and leaves nothing at home', async () => {
  answer = () => new Response(ascii('keyring'))
  for (let times = 0; times < 30; times++) {
    pace.noteVisit()
    await get()
  }
  expect(asked).toHaveLength(30)
  expect(Object.keys(localStorage)).toEqual([])
  answer = () => page(403)
  await failure(get())
  for (let times = 0; times < 7; times++) pace.noteVisit()
  pace.askAgain()
  await failure(get())
  expect(asked).toHaveLength(31)
  await passes(10 * minute)
  await failure(get())
  expect(asked).toHaveLength(32)
})

test('the exchange goes on as soon as the storage answers, whoever asked it, in this tab or in another one', async () => {
  for (const other of [{ pace, get }, await openPage()]) {
    answer = () => page(403)
    await openStorage(new VaultStorage(vault, token()))
    await passes(minute)
    expect(sending.value.problem).toBe('away')
    answer = () => new Response(ascii('keyring'))
    other.pace.askAgain()
    await other.get()
    await passes(1_000)
    expect(sending.value.problem).toBeNull()
    await openStorage(null)
    await passes(10 * minute)
  }
})

test('a device is taken out at once though the storage was left alone, and no more than five times', async () => {
  await openStorage(new VaultStorage(vault, token()))
  await passes(minute)
  const device = identifierOf(new Uint8Array(16).fill(3))
  asked = []
  answer = () => new Response(null, { status: 204 })
  await revoke(vault, [device])
  await passes(1_000)
  expect(asked.length).toBeGreaterThan(0)
  answer = () => page(403)
  asked = []
  for (let times = 0; times < 60; times++) {
    await revoke(vault, [device])
    await passes(10_000)
  }
  assertNeverMoreThanFive()
})

test('a device that slept for the quarter of an hour asks soon after', async () => {
  await openStorage(new VaultStorage(vault, token()))
  await passes(minute)
  answer = () => new Response(ascii('keyring'))
  // Its timers stood still.
  vi.setSystemTime(Date.now() + 60 * minute)
  await passes(minute)
  expect(sending.value.problem).toBeNull()
})
