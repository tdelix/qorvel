import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest'
import { ascii, base64url, concat, readBase64url, u32 } from '../crypto/bytes.ts'
import { sha256 } from '../crypto/hash.ts'
import { identifierOf } from '../crypto/identifier.ts'
import { Secret } from '../crypto/secret.ts'
import { askUntil } from './ask-until.ts'
import { Mailbox } from './mailbox.ts'
import { recoveryStorage } from './recovery-storage.ts'
import { pace } from './storage-pace.ts'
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
let page: EventTarget & { visibilityState: string }

beforeEach(() => {
  vi.useFakeTimers()
  pace.forget()
  vi.spyOn(Math, 'random').mockReturnValue(0)
  answers = []
  asked = []
  start = Date.now()
  page = Object.assign(new EventTarget(), { visibilityState: 'visible' })
  vi.stubGlobal('document', page)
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

const show = (visibilityState: string) => {
  page.visibilityState = visibilityState
  page.dispatchEvent(new Event('visibilitychange'))
}
const waits = () => asked.slice(1).map(({ at }, index) => at - asked[index]!.at)

test('a page of the longest entries has the time to come, or to leave, on a slow line', async () => {
  answers = ['silence']
  const held = { bytes: ascii('keyring'), epoch: 1 }
  const storage = new VaultStorage(vault, token())
  for (const asking of [() => storage.readSince(held, null), () => storage.append(held, [], { isAgain: true })]) {
    let end: unknown = null
    void failure(asking()).then((error) => (end = error))
    await vi.advanceTimersByTimeAsync(599_000)
    expect(end).toBeNull()
    await vi.advanceTimersByTimeAsync(2000)
    expect(end).toBeInstanceOf(StorageUnreachable)
  }
})

test('an empty slot is asked again after 2 s, then every 4 s, and a quarter more at most', async () => {
  for (const [random, expected] of [[0, [2000, 4000, 4000, 4000]], [0.9999, [2500, 5000, 5000, 5000]]] as const) {
    asked = []
    vi.mocked(Math.random).mockReturnValue(random)
    answers = [...Array.from({ length: 4 }, () => answer(204)), answer(200, ascii('here'))]
    const slot = new Mailbox(mailbox, never()).waitFor('response')
    await vi.runAllTimersAsync()
    expect(await slot).toEqual(ascii('here'))
    expect(waits().map((wait) => Math.round(wait / 10) * 10)).toEqual(expected)
    expect(new Set(asked.map(({ path }) => path))).toEqual(new Set([`/api/v1/pairing/${mailbox}/response`]))
  }
})

test('whenever the other device lets this one in, it is seen within 6 s, and never by two asks at once', async () => {
  vi.mocked(Math.random).mockReturnValue(0.9999)
  const enrolled = JSON.stringify({ deviceToken: written })
  for (let approvedAfter = 0; approvedAfter < 290_000; approvedAfter += 1700) {
    const begun = Date.now()
    let [underWay, most] = [0, 0]
    vi.stubGlobal('fetch', async () => {
      most = Math.max(most, ++underWay)
      const isApproved = Date.now() - begun >= approvedAfter
      await new Promise((resolve) => setTimeout(resolve, 400))
      underWay--
      return isApproved ? answer(201, enrolled) : answer(202)
    })
    let seenAfter = Infinity
    const waiting = new Mailbox(mailbox, never()).enrol(token()).then(() => (seenAfter = Date.now() - begun))
    await vi.runAllTimersAsync()
    await waiting
    expect(seenAfter - approvedAfter).toBeLessThanOrEqual(6000)
    expect(most).toBe(1)
  }
})

test('a storage that is down is left alone, twice as long each time, 120 s at most, then asked as before', async () => {
  // Beyond the life of a mailbox, which ends its waits.
  answers = [...Array.from({ length: 8 }, () => new TypeError('down')), answer(204), new TypeError('down'), answer(200, ascii('here'))]
  const found = askUntil(async () => ((await ask({ method: 'GET', path: '', expected: [200, 204] })).status === 200 ? 'here' : null), never())
  await vi.runAllTimersAsync()
  expect(await found).toBe('here')
  expect(waits()).toEqual([2000, 4000, 8000, 16_000, 32_000, 64_000, 120_000, 120_000, 2000, 2000])
})

test('an overloaded storage is not asked again before the time it gives', async () => {
  answers = [answer(503), refusal(429, 'rate_limited', { 'Retry-After': '30' }), refusal(503, 'busy', { 'Retry-After': '99999999999' }), answer(200, ascii('here'))]
  const found = askUntil(() => ask({ method: 'GET', path: '', expected: [200] }), never())
  await vi.runAllTimersAsync()
  await found
  expect(asked.map(({ at }) => at)).toEqual([0, 2000, 32_000, 3_632_000])
})

test('nothing is asked once the mailbox is gone, whatever the storage does', async () => {
  for (const last of [answer(204), new TypeError('down'), 'silence', refusal(429, 'rate_limited', { 'Retry-After': '600' })] as const) {
    asked = []
    start = Date.now()
    answers = [last]
    const open = new Mailbox(mailbox, never())
    const ended = failure(open.waitFor('response')).then((error) => [error, Date.now() - start])
    await vi.runAllTimersAsync()
    expect(await ended).toEqual([expect.objectContaining({ status: 404, code: 'not_found' }), 300_000])
    const count = asked.length
    for (const late of [open.fill('reveal', ascii('mine')), open.waitFor('response'), open.enrol(token())]) expect(await failure(late)).toMatchObject({ status: 404 })
    await vi.advanceTimersByTimeAsync(600_000)
    expect(asked).toHaveLength(count)
    expect(vi.getTimerCount()).toBe(0)
  }
})

test('a page that nobody sees asks nothing, and asks as soon as it is seen again', async () => {
  answers = [answer(204)]
  const leaving = new AbortController()
  const stopped = failure(new Mailbox(mailbox, leaving.signal).waitFor('response'))
  await vi.advanceTimersByTimeAsync(1000)
  show('hidden')
  await vi.advanceTimersByTimeAsync(60_000)
  expect(asked).toHaveLength(1)
  show('visible')
  await vi.advanceTimersByTimeAsync(0)
  expect(asked).toHaveLength(2)
  // Coming and going does not make it ask sooner.
  for (let turns = 0; turns < 5; turns++) ['hidden', 'visible'].forEach(show)
  await vi.advanceTimersByTimeAsync(1000)
  expect(asked).toHaveLength(2)
  show('hidden')
  await vi.advanceTimersByTimeAsync(60_000)
  leaving.abort()
  expect(await stopped).toBe(leaving.signal.reason)
  show('visible')
  await vi.advanceTimersByTimeAsync(60_000)
  expect(asked).toHaveLength(2)
})

test('any other refusal ends the wait', async () => {
  answers = [refusal(404, 'not_found')]
  expect(await failure(new Mailbox(mailbox, never()).waitFor('response'))).toMatchObject({ status: 404, code: 'not_found' })
  answers = [refusal(401, 'token_invalid')]
  expect(await failure(new Mailbox(mailbox, never()).enrol(token()))).toMatchObject({ status: 401, code: 'token_invalid' })
  answers = [refusal(409, 'device_exists')]
  expect(await failure(new Mailbox(mailbox, never()).enrol(token()))).toMatchObject({ status: 409, code: 'device_exists' })
  expect(asked).toHaveLength(3)
})

test('whoever leaves stops everything, between two asks or during one', async () => {
  for (const [first, pending] of [[answer(204), 0], ['silence', 1]] as const) {
    asked = []
    answers = [first]
    const leaving = new AbortController()
    const stopped = failure(new Mailbox(mailbox, leaving.signal).waitFor('response'))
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
  await failure(new Mailbox(mailbox, AbortSignal.abort()).waitFor('response'))
  await failure(new Mailbox(mailbox, AbortSignal.abort()).fill('reveal', ascii('mine')))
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
  const enrolled = new Mailbox(mailbox, never()).enrol(token())
  await vi.runAllTimersAsync()
  expect((await enrolled).read((bytes) => [...bytes])).toEqual(Array(32).fill(5))
  expect(asked.map(({ path, init }) => [path, init.method, init.headers])).toEqual(Array(2).fill([`/api/v1/pairing/${mailbox}/enrolment`, 'POST', { Authorization: `Bearer ${written}` }]))
})

test('the keyring in force comes with its number, and with the last version that the words signed when the storage knows it', async () => {
  const asks = async (headers: Record<string, string>) => {
    answers = [answer(200, 'sealed', headers)]
    return new VaultStorage(vault, token()).keyringInForce()
  }
  expect(await asks({ ETag: '"7"', 'X-QorveL-Words-Version': '3' })).toEqual({ bytes: ascii('sealed'), version: 7, wordsVersion: 3 })
  expect(await asks({ ETag: 'W/"12"' })).toMatchObject({ version: 12, wordsVersion: null })
  expect(await asks({ ETag: '"1"', 'X-QorveL-Words-Version': '-1' })).toMatchObject({ version: 1, wordsVersion: null })
  expect(await failure(asks({}))).toMatchObject({ name: 'StorageRefusal', status: 200 })
})

test('an answer without a token of 32 bytes is a refusal, not asked again', async () => {
  for (const body of ['', 'null', '{}', '{"deviceToken":5}', '{"deviceToken":"AAAA"}']) {
    answers = [answer(201, body)]
    expect(await failure(new Mailbox(mailbox, never()).enrol(token()))).toMatchObject({ status: 201, code: null })
  }
  expect(asked).toHaveLength(5)
})

test('a slot is filled with the bytes given, once', async () => {
  answers = [refusal(409, 'slot_taken')]
  expect(await failure(new Mailbox(mailbox, never()).fill('commitment', ascii('mine')))).toMatchObject({ status: 409, code: 'slot_taken' })
  expect(asked).toHaveLength(1)
  expect(asked[0]).toMatchObject({ path: `/api/v1/pairing/${mailbox}/commitment`, init: { method: 'PUT', body: ascii('mine') } })
  expect(asked[0]!.init.headers).not.toHaveProperty('Authorization')
})

describe('a mailbox that this device wrote in', () => {
  const closings = () => asked.filter(({ init }) => init.method === 'DELETE')
  /** One in which this device left its first message; what follows is given by `next`. */
  const begun = async (next: Answer[], signal: AbortSignal = never()) => {
    answers = [answer(204)]
    const open = new Mailbox(mailbox, signal)
    await open.fill('commitment', ascii('mine'))
    answers = next
    return open
  }
  /** What was left with the first message is the hash of the token that closes it, and nobody else has either. */
  const expectClosedOnce = () => {
    expect(closings()).toHaveLength(1)
    const [{ path, init }] = closings() as [(typeof asked)[0]]
    expect(path).toBe(`/api/v1/pairing/${mailbox}`)
    expect(init.keepalive, 'it leaves though the page goes').toBe(true)
    const { Authorization } = init.headers as Record<string, string>
    const token = readBase64url(Authorization!.replace('Bearer ', ''))!
    expect(token).toHaveLength(32)
    expect((asked[0]!.init.headers as Record<string, string>)['X-Close-Token-Hash']).toBe(base64url(sha256(token)))
  }

  test('is closed when the user leaves, or says no, during an ask or between two', async () => {
    for (const next of [answer(204), 'silence'] as const) {
      asked = []
      const leaving = new AbortController()
      const open = await begun([next], leaving.signal)
      const stopped = failure(open.waitFor('response'))
      await vi.advanceTimersByTimeAsync(1000)
      leaving.abort()
      expect(await stopped).toBe(leaving.signal.reason)
      await vi.advanceTimersByTimeAsync(600_000)
      expectClosedOnce()
    }
    asked = []
    const leaving = new AbortController()
    const open = await begun([answer(204)], leaving.signal)
    await open.close()
    await open.close()
    expect(await failure(open.fill('reveal', ascii('mine'))), 'nothing more is left in it').toMatchObject({ status: 404 })
    leaving.abort()
    await vi.runAllTimersAsync()
    expectClosedOnce()
    expect(vi.getTimerCount()).toBe(0)
  })

  test('is closed when its time is over, and when the storage refuses what follows or is away', async () => {
    const waiting = failure((await begun([answer(204)])).waitFor('response'))
    await vi.runAllTimersAsync()
    expect(await waiting).toMatchObject({ status: 404 })
    expectClosedOnce()
    for (const next of [refusal(409, 'slot_out_of_order'), refusal(409, 'slot_taken'), new TypeError('down')]) {
      asked = []
      const open = await begun([next, answer(204)])
      expect(await failure(open.fill('reveal', ascii('mine')))).not.toBeNull()
      expectClosedOnce()
    }
  })

  test('is closed when the answer to the first message was lost: the storage may have taken it', async () => {
    answers = [new TypeError('down'), answer(204)]
    expect(await failure(new Mailbox(mailbox, never()).fill('commitment', ascii('mine')))).toBeInstanceOf(StorageUnreachable)
    expectClosedOnce()
  })

  test('is closed for good when the user leaves while the first message is on its way, which may come after what closes it', async () => {
    for (const [last, closed] of [[answer(204), 2], [refusal(409, 'slot_taken'), 1]] as const) {
      asked = []
      let arrive = (_: Response) => {}
      const ask = fetch
      vi.stubGlobal('fetch', (path: string, init: RequestInit) => {
        const given = ask(path, init)
        if (init.method !== 'PUT') return given
        return new Promise<Response>((resolve, reject) => {
          arrive = resolve
          init.signal!.addEventListener('abort', () => reject(init.signal!.reason))
        })
      })
      answers = [answer(204), refusal(404, 'not_found'), answer(204)]
      const leaving = new AbortController()
      const filled = failure(new Mailbox(mailbox, leaving.signal).fill('commitment', ascii('mine')))
      await vi.advanceTimersByTimeAsync(100)
      leaving.abort()
      expect(await filled, 'nobody waits for it').toBe(leaving.signal.reason)
      await vi.advanceTimersByTimeAsync(100)
      expect(closings()).toHaveLength(1)
      arrive(last)
      for (let turns = 0; turns < 20; turns++) await vi.advanceTimersByTimeAsync(10)
      expect(closings()).toHaveLength(closed)
      vi.stubGlobal('fetch', ask)
    }
  })

  test('is left alone when it is gone, when it is that of another device, and once this one has its token', async () => {
    for (const gone of [refusal(404, 'not_found'), refusal(401, 'token_invalid')]) {
      const leaving = new AbortController()
      const open = await begun([gone], leaving.signal)
      expect(await failure(open.enrol(token()))).not.toBeNull()
      leaving.abort()
    }
    answers = [refusal(409, 'slot_taken')]
    await failure(new Mailbox(mailbox, never()).fill('commitment', ascii('mine')))
    const leaving = new AbortController()
    const open = await begun([answer(201, JSON.stringify({ deviceToken: written }))], leaving.signal)
    await open.enrol(token())
    leaving.abort()
    await open.close()
    await vi.runAllTimersAsync()
    expect(closings()).toHaveLength(0)
  })

  test('closing it never fails, nor lasts, whatever the storage does', async () => {
    for (const next of ['silence', new TypeError('down'), refusal(401, 'token_invalid'), refusal(503, 'busy')] as const) {
      asked = []
      const open = await begun([next])
      const begunAt = Date.now()
      let closedAfter = 0
      void open.close().then(() => (closedAfter = Date.now() - begunAt + 1))
      await vi.runAllTimersAsync()
      expect(closedAfter).toBeGreaterThan(0)
      expect(closedAfter).toBeLessThanOrEqual(5001)
      expect(closings()).toHaveLength(1)
    }
  })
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

test('the words say which keyring they saw in force, and nothing is replaced when it is another one', async () => {
  answers = [answer(204)]
  expect(await recoveryStorage.swapKeyring(vault, 3, sha256(ascii('seen')), ascii('next'), token())).toBe(true)
  expect(asked[0]!.init.headers).toEqual({
    ...{ Authorization: `Bearer ${written}`, 'If-Match': '"3"', 'Content-Type': 'application/octet-stream' },
    'X-QorveL-Keyring-Hash': base64url(sha256(ascii('seen'))),
  })
  answers = [refusal(412, 'keyring_changed')]
  expect(await recoveryStorage.swapKeyring(vault, 3, sha256(ascii('seen')), ascii('next'), token())).toBe(false)
})

test('the words cut everyone off but those they keep in one ask, and a storage that cannot do so is told from one that had a change', async () => {
  const keep = (noise: Uint8Array | null = null) => recoveryStorage.keepOnly(vault, [mailbox], { version: 3, bytes: ascii('last') }, noise, token())
  answers = [new Response(null, { status: 204, headers: { 'X-QorveL-Keyring-Hash': base64url(sha256(ascii('in force'))) } })]
  expect(await keep()).toEqual(sha256(ascii('in force')))
  expect(await keep(ascii('noise'))).toEqual(sha256(ascii('in force')))
  expect(asked.map(({ path, init }) => `${init.method} ${path}`)).toEqual(Array(2).fill(`PUT /api/v1/vaults/${vault}/kept-devices`))
  const seen = { kept: [mailbox], version: 3, hash: base64url(sha256(ascii('last'))) }
  expect(asked.map(({ init }) => JSON.parse(String(init.body)))).toEqual([seen, { ...seen, noise: base64url(sha256(ascii('noise'))) }])
  answers = [refusal(412, 'keyring_changed')]
  expect(await keep()).toBe('changed')
  for (const refused of [refusal(404, 'not_found'), new Response(null, { status: 404 }), new Response(null, { status: 405 })]) {
    answers = [refused]
    expect(await keep()).toBe('oldStorage')
  }
  answers = [answer(204)]
  expect(await failure(keep()), 'one that does not say what is in force').toMatchObject({ status: 204 })
  answers = [refusal(403, 'forbidden')]
  expect(await failure(keep())).toMatchObject({ status: 403 })
})

test('the token of the words finds a vault, and gives a device its own; a device is dropped with that one', async () => {
  answers = [answer(200, JSON.stringify({ vault }))]
  expect(await recoveryStorage.findVault(token())).toBe(vault)
  answers = [answer(200, '{}')]
  expect(await failure(recoveryStorage.findVault(token()))).toMatchObject({ status: 200 })
  answers = [refusal(401, 'token_invalid')]
  expect(await recoveryStorage.findVault(token())).toBeNull()
  answers = [refusal(429, 'too_many')]
  expect(await failure(recoveryStorage.findVault(token()))).toMatchObject({ status: 429 })
  answers = [answer(201, JSON.stringify({ deviceToken: written }))]
  expect((await recoveryStorage.addDevice(vault, mailbox, token())).read(base64url)).toBe(written)
  answers = [refusal(409, 'device_exists')]
  expect(await failure(recoveryStorage.addDevice(vault, mailbox, token()))).toMatchObject({ status: 409 })
  answers = [answer(204)]
  await new VaultStorage(vault, token()).dropDevice(mailbox)
  expect(asked.map(({ path, init }) => `${init.method} ${path}`).filter((one, index, all) => all.indexOf(one) === index)).toEqual([
    'GET /api/v1/recovery',
    `POST /api/v1/vaults/${vault}/devices`,
    `DELETE /api/v1/vaults/${vault}/devices/${mailbox}`,
  ])
  expect(asked[4]!.init.body).toBe(JSON.stringify({ device: mailbox }))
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

const sealed = (epoch: number, fill = 1) => concat(Uint8Array.of(1), u32(epoch), new Uint8Array(16 + 24 + 256 + 16).fill(fill))
const held = { bytes: ascii('ring'), epoch: 2 }
const pageOf = (entries: unknown, more: unknown = {}) => answer(200, JSON.stringify({ entries, cursor: 'c/1', more: false, snapshot: null, ...(more as object) }))

test('the journal is read from a cursor, with what comes after it', async () => {
  const storage = new VaultStorage(vault, token())
  const [one, two] = [sealed(1), sealed(2)]
  answers = [pageOf([one, two].map(base64url), { more: true, snapshot: { blob: mailbox, header: base64url(one), covers: 'c/0' } })]
  expect(await storage.readSince(held, null)).toEqual({ entries: [one, two], cursor: 'c/1', hasMore: true, snapshot: { attachment: mailbox, header: one, covers: 'c/0' } })
  answers = [pageOf([])]
  expect(await storage.readSince(held, 'c/1&limit=9', { limit: 5 })).toEqual({ entries: [], cursor: 'c/1', hasMore: false, snapshot: null })
  expect(asked.map(({ path, init }) => [path.split('/').at(-1), init.method])).toEqual([['entries?limit=20', 'GET'], ['entries?limit=5&after=c%2F1%26limit%3D9', 'GET']])
  answers = [refusal(400, 'cursor_invalid')]
  expect(await failure(storage.readSince(held, 'gone'))).toMatchObject({ status: 400, code: 'cursor_invalid' })
})

test('each answer that says its time tells how far the two clocks are, a refusal included', async () => {
  const storage = new VaultStorage(vault, token())
  vi.setSystemTime(new Date('2026-12-23T12:00:00Z'))
  const at = (Date: string) => ({ Date })
  answers = [answer(200, ascii('ring'))]
  await storage.keyring()
  expect(storage.skewMillis).toBeNull()
  answers = [answer(200, ascii('ring'), at('Wed, 23 Dec 2026 12:06:00 GMT'))]
  await storage.keyring()
  expect(storage.skewMillis).toBe(360_000)
  answers = [refusal(401, 'token_invalid', at('Wed, 23 Dec 2026 11:59:00 GMT'))]
  await failure(storage.keyring())
  expect(storage.skewMillis).toBe(-60_000)
  answers = [answer(200, ascii('ring'), at('no date'))]
  await storage.keyring()
  expect(storage.skewMillis).toBe(-60_000)
})

test('nothing of a page under a later vault key is given, not even where it ends', async () => {
  const storage = new VaultStorage(vault, token())
  const late = base64url(sealed(3))
  answers = [pageOf([base64url(sealed(2)), late])]
  expect(await storage.readSince(held, null)).toBeNull()
  answers = [pageOf([], { snapshot: { blob: mailbox, header: late, covers: 'c' } })]
  expect(await storage.readSince(held, null)).toBeNull()
  // Nobody has a later keyring: one stray entry does not stop the reading for good.
  answers = [pageOf([late])]
  expect(await storage.readSince(held, null, { isKeyringLast: true })).toMatchObject({ entries: [sealed(3)], cursor: 'c/1' })
  // What has no known form is for whoever opens it to leave out.
  answers = [pageOf([base64url(ascii('no entry'))])]
  expect(await storage.readSince(held, null)).toMatchObject({ entries: [ascii('no entry')] })
})

test('a page that says something else than a page is a refusal', async () => {
  const snapshot = { blob: mailbox, header: 'AAAA', covers: 'c' }
  const wrong = [
    ...[pageOf('AAAA'), pageOf([5]), pageOf(['*']), pageOf([], { cursor: 5 }), pageOf([], { more: 1 }), pageOf([], { snapshot: undefined }), pageOf([], { snapshot: 5 }), answer(200, 'null'), answer(200)],
    ...[{ blob: 'x' }, { header: 5 }, { covers: null }].map((change) => pageOf([], { snapshot: { ...snapshot, ...change } })),
  ]
  for (const one of wrong) {
    answers = [one]
    expect(await failure(new VaultStorage(vault, token()).readSince(held, null))).toMatchObject({ name: 'StorageRefusal', status: 200 })
  }
})

test('entries leave only under the keyring in force', async () => {
  const storage = new VaultStorage(vault, token())
  const entries = [sealed(2), sealed(2, 7)]
  answers = [answer(200, ascii('ring')), answer(200, '{"cursor":"c"}')]
  expect(await storage.append(held, entries)).toBe(true)
  expect(asked.map(({ path, init }) => [path.split('/').at(-1), init.method])).toEqual([['keyring', 'GET'], ['entries', 'POST']])
  expect(asked[1]!.init.headers).toEqual({ Authorization: `Bearer ${written}`, 'Content-Type': 'application/json' })
  expect(JSON.parse(asked[1]!.init.body as string)).toEqual({ entries: entries.map(base64url) })

  // Someone changed the devices or the key meanwhile, or the storage goes back in time.
  asked = []
  answers = [answer(200, ascii('another ring'))]
  expect(await storage.append(held, entries)).toBe(false)
  expect(asked.map(({ init }) => init.method)).toEqual(['GET'])

  // Sealed before the key changed, or by mistake.
  asked = []
  for (const epoch of [1, 3]) expect(await failure(storage.append(held, [sealed(2), sealed(epoch)]))).toBeInstanceOf(RangeError)
  expect(asked).toHaveLength(0)
  // The key changed between the reading of the keyring and the sending.
  for (const code of ['epoch_older', 'epoch_newer']) {
    answers = [answer(200, ascii('ring')), refusal(409, code)]
    expect(await storage.append(held, entries), code).toBe(false)
  }
  // Sent before, its answer lost: the storage alone knows whether it has them.
  asked = []
  answers = [answer(200, '{"cursor":"c"}'), refusal(409, 'epoch_older')]
  for (const isStored of [true, false]) expect(await storage.append(held, [sealed(1), sealed(2)], { isAgain: true })).toBe(isStored)
  expect(asked.map(({ init }) => init.method)).toEqual(['POST', 'POST'])
  expect(await failure(storage.append(held, [sealed(3)], { isAgain: true }))).toBeInstanceOf(RangeError)
  answers = [answer(200, ascii('ring')), refusal(409, 'entry_exists')]
  expect(await failure(storage.append(held, entries))).toMatchObject({ status: 409, code: 'entry_exists' })
})

test('entries say which attachments they name, and nothing of it when there is none', async () => {
  const storage = new VaultStorage(vault, token())
  const held = { bytes: ascii('ring'), epoch: 0 }
  answers = [answer(200, '{"cursor":"c"}')]
  await storage.append(held, [], { isAgain: true, files: [mailbox] })
  await storage.append(held, [], { isAgain: true })
  expect(asked.map(({ init }) => JSON.parse(init.body as string))).toEqual([{ entries: [], blobs: [mailbox] }, { entries: [] }])
  answers = [refusal(409, 'blob_missing')]
  expect(await failure(storage.append(held, [], { isAgain: true, files: [mailbox] }))).toMatchObject({ status: 409, code: 'blob_missing' })
})

test('an attachment is stored, read whole and deleted, and has 10 minutes to pass', async () => {
  const storage = new VaultStorage(vault, token())
  answers = [answer(201)]
  await storage.putAttachment(mailbox, ascii('sealed'))
  expect(asked[0]).toMatchObject({ path: `/api/v1/vaults/${vault}/blobs/${mailbox}?for=entry`, init: { method: 'PUT', body: ascii('sealed') } })
  answers = [answer(200, ascii('sealed'))]
  expect(await storage.attachment(mailbox)).toEqual(ascii('sealed'))
  answers = [refusal(404, 'not_found')]
  expect(await storage.attachment(mailbox)).toBeNull()
  answers = [answer(204)]
  await storage.dropAttachment(mailbox)
  expect(asked.at(-1)).toMatchObject({ path: `/api/v1/vaults/${vault}/blobs/${mailbox}`, init: { method: 'DELETE' } })
  answers = ['silence']
  for (const asking of [() => storage.attachment(mailbox), () => storage.putAttachment(mailbox, ascii('sealed'))]) {
    asked = []
    const failed = failure(asking())
    await vi.advanceTimersByTimeAsync(599_999)
    expect(asked[0]!.init.signal!.aborted).toBe(false)
    await vi.advanceTimersByTimeAsync(1)
    expect(await failed).toBeInstanceOf(StorageUnreachable)
  }
})
