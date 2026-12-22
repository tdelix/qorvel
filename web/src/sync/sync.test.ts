import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { ascii, base64url } from '../crypto/bytes.ts'
import { identifierOf } from '../crypto/identifier.ts'
import { Secret } from '../crypto/secret.ts'
import { enrol, fillSlot, waitForSlot } from './mailbox.ts'
import { ask, StorageRefusal, StorageUnreachable } from './storage.ts'
import { VaultStorage } from './vault-storage.ts'

const mailbox = identifierOf(new Uint8Array(16).fill(7))
const vault = identifierOf(new Uint8Array(16).fill(8))
const token = () => new Secret(new Uint8Array(32).fill(9))
const written = base64url(new Uint8Array(32).fill(9))
const answer = (status: number, body: BodyInit | null = null, headers: Record<string, string> = {}) => new Response(body, { status, headers })
const refusal = (status: number, code: string, headers = {}) => answer(status, JSON.stringify({ code }), headers)

type Answer = Response | Error | 'silence'
let answers: Answer[]
let asked: { at: number; path: string; init: RequestInit }[]
let start: number

beforeEach(() => {
  vi.useFakeTimers()
  vi.spyOn(Math, 'random').mockReturnValue(0)
  answers = []
  asked = []
  start = Date.now()
  vi.stubGlobal('fetch', (path: string, init: RequestInit) => {
    asked.push({ at: Date.now() - start, path, init })
    const next = answers.length > 1 ? answers.shift()! : answers[0]!
    if (next instanceof Error) return Promise.reject(next)
    if (next === 'silence') return new Promise((_, reject) => init.signal!.addEventListener('abort', () => reject(init.signal!.reason)))
    return Promise.resolve(next.clone())
  })
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

const never = () => new AbortController().signal
const failure = (promise: Promise<unknown>) => promise.then(() => null, (error: unknown) => error)

test('an empty slot is asked again after 2 s, twice as long each time, 120 s at most', async () => {
  answers = [...Array.from({ length: 8 }, () => answer(204)), answer(200, ascii('here'))]
  const slot = waitForSlot(mailbox, 'response', never())
  await vi.runAllTimersAsync()
  expect(await slot).toEqual(ascii('here'))
  expect(asked.map(({ at }, index) => at - (asked[index - 1]?.at ?? 0))).toEqual([0, 2000, 4000, 8000, 16_000, 32_000, 64_000, 120_000, 120_000])
  expect(new Set(asked.map(({ path }) => path))).toEqual(new Set([`/api/v1/pairing/${mailbox}/response`]))
})

test('the waits are spread out by a quarter at most', async () => {
  vi.mocked(Math.random).mockReturnValue(0.999)
  answers = [answer(204), answer(200, ascii('here'))]
  const slot = waitForSlot(mailbox, 'response', never())
  await vi.advanceTimersByTimeAsync(2498)
  expect(asked).toHaveLength(1)
  await vi.advanceTimersByTimeAsync(2)
  await slot
  expect(asked).toHaveLength(2)
})

test('a storage that is down or overloaded is asked again, not before the time it gives', async () => {
  answers = [new TypeError('down'), answer(503), refusal(429, 'rate_limited', { 'Retry-After': '30' }), refusal(429, 'rate_limited', { 'Retry-After': '99999999999' }), answer(200, ascii('here'))]
  const slot = waitForSlot(mailbox, 'response', never())
  await vi.runAllTimersAsync()
  await slot
  expect(asked.map(({ at }) => at)).toEqual([0, 2000, 6000, 36_000, 3_636_000])
})

test('any other refusal ends the wait', async () => {
  answers = [refusal(404, 'not_found')]
  expect(await failure(waitForSlot(mailbox, 'response', never()))).toMatchObject({ status: 404, code: 'not_found' })
  answers = [refusal(401, 'token_invalid')]
  expect(await failure(enrol(mailbox, token(), never()))).toMatchObject({ status: 401, code: 'token_invalid' })
  answers = [refusal(409, 'device_exists')]
  expect(await failure(enrol(mailbox, token(), never()))).toMatchObject({ status: 409, code: 'device_exists' })
  expect(asked).toHaveLength(3)
})

test('whoever leaves stops everything, between two asks or during one', async () => {
  for (const [first, pending] of [[answer(204), 0], ['silence', 1]] as const) {
    asked = []
    answers = [first]
    const leaving = new AbortController()
    const stopped = failure(waitForSlot(mailbox, 'response', leaving.signal))
    await vi.advanceTimersByTimeAsync(1000)
    expect(asked).toHaveLength(1)
    expect(asked[0]!.init.signal!.aborted).toBe(false)
    leaving.abort()
    expect(await stopped).toBe(leaving.signal.reason)
    expect(asked[0]!.init.signal!.aborted).toBe(pending === 1)
    expect(vi.getTimerCount()).toBe(0)
    await vi.advanceTimersByTimeAsync(600_000)
    expect(asked).toHaveLength(1)
  }
  asked = []
  await failure(waitForSlot(mailbox, 'response', AbortSignal.abort()))
  await failure(fillSlot(mailbox, 'reveal', ascii('mine'), AbortSignal.abort()))
  expect(asked).toHaveLength(0)
})

test('a storage that stays silent counts as down after 30 s', async () => {
  answers = ['silence']
  const failed = failure(new VaultStorage(vault, token()).keyring())
  await vi.advanceTimersByTimeAsync(29_999)
  expect(asked[0]!.init.signal!.aborted).toBe(false)
  await vi.advanceTimersByTimeAsync(1)
  expect(await failed).toBeInstanceOf(StorageUnreachable)
})

test('the enrolment waits for the approval and gives the token of the device', async () => {
  answers = [answer(202), answer(201, JSON.stringify({ deviceToken: base64url(new Uint8Array(32).fill(5)) }))]
  const enrolled = enrol(mailbox, token(), never())
  await vi.runAllTimersAsync()
  expect((await enrolled).read((bytes) => [...bytes])).toEqual(Array(32).fill(5))
  expect(asked.map(({ path, init }) => [path, init.method, init.headers])).toEqual(Array(2).fill([`/api/v1/pairing/${mailbox}/enrolment`, 'POST', { Authorization: `Bearer ${written}` }]))
})

test('an answer without a token of 32 bytes is a refusal, not asked again', async () => {
  for (const body of ['', 'null', '{}', '{"deviceToken":5}', '{"deviceToken":"AAAA"}']) {
    answers = [answer(201, body)]
    expect(await failure(enrol(mailbox, token(), never()))).toMatchObject({ status: 201, code: null })
  }
  expect(asked).toHaveLength(5)
})

test('a slot is filled with the bytes given, once', async () => {
  answers = [refusal(409, 'slot_taken')]
  expect(await failure(fillSlot(mailbox, 'commitment', ascii('mine')))).toMatchObject({ status: 409, code: 'slot_taken' })
  expect(asked).toHaveLength(1)
  expect(asked[0]).toMatchObject({ path: `/api/v1/pairing/${mailbox}/commitment`, init: { method: 'PUT', body: ascii('mine') } })
  expect(asked[0]!.init.headers).not.toHaveProperty('Authorization')
})

test('the keyring is read, and replaced only if it is still the expected one', async () => {
  const storage = new VaultStorage(vault, token())
  answers = [answer(200, ascii('ring'))]
  expect(await storage.keyring()).toEqual(ascii('ring'))
  expect(await storage.keyringVersion(3)).toEqual(ascii('ring'))
  answers = [refusal(404, 'not_found')]
  expect(await storage.keyringVersion(4)).toBeNull()
  answers = [answer(204)]
  expect(await storage.swapKeyring(3, ascii('next'))).toBe(true)
  answers = [refusal(412, 'keyring_changed')]
  expect(await storage.swapKeyring(3, ascii('next'))).toBe(false)
  answers = [refusal(403, 'forbidden')]
  for (const refused of [storage.keyring(), storage.keyringVersion(3), storage.swapKeyring(3, ascii('next'))]) expect(await failure(refused)).toMatchObject({ status: 403 })
  expect(asked.map(({ path }) => path.replace(`/api/v1/vaults/${vault}/keyring`, ''))).toEqual(['', '/3', '/4', '', '', '', '/3', ''])
  expect(asked[3]!.init.headers).toEqual({ Authorization: `Bearer ${written}`, 'If-Match': '"3"', 'Content-Type': 'application/octet-stream' })
})

test('the browser is told to keep nothing, and no error tells an address or a token', async () => {
  answers = [answer(200)]
  await new VaultStorage(vault, token()).keyring()
  expect(asked[0]!.init).toMatchObject({ cache: 'no-store', credentials: 'omit', mode: 'same-origin', redirect: 'error', referrerPolicy: 'no-referrer' })
  const errors = []
  for (const failing of [new TypeError(`cannot fetch ${mailbox}`), refusal(400, mailbox), refusal(400, `${mailbox} ${written}`), answer(502, `<p>${mailbox}</p>`)]) {
    answers = [failing]
    errors.push(await failure(ask({ method: 'GET', path: `/pairing/${mailbox}/reveal`, expected: [200], token: token() })))
  }
  expect(errors.map((error) => error instanceof StorageRefusal || error instanceof StorageUnreachable)).toEqual([true, true, true, true])
  for (const error of errors as Error[]) expect(`${error.name} ${error.message} ${JSON.stringify(error)} ${String(error.cause)}`).not.toMatch(new RegExp(`${mailbox}|${written}`))
})
