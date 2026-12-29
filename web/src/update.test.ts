import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { pace } from './sync/storage-pace.ts'
import { keepOffline } from './update.tsx'

const page = () => new Response('<html></html>', { status: 403, headers: { 'Content-Type': 'text/html' } })
let answer: () => Response
let asked: string[]
let known: Registration | undefined
const controller = {}

class Registration extends EventTarget {
  waiting = null
  installing = null
  active = {}
  update = vi.fn(async () => {})
}
const register = vi.fn(async () => (known = new Registration()))

beforeEach(() => {
  vi.useFakeTimers()
  pace.forget()
  asked = []
  register.mockClear()
  known = new Registration()
  vi.stubGlobal('document', Object.assign(new EventTarget(), { visibilityState: 'visible' }))
  vi.stubGlobal('navigator', {
    locks: navigator.locks,
    serviceWorker: Object.assign(new EventTarget(), { controller, register, getRegistration: async () => known }),
  })
  vi.stubGlobal('fetch', async (path: string) => {
    asked.push(path)
    return answer()
  })
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

const looked = async () => {
  document.dispatchEvent(new Event('visibilitychange'))
  await vi.advanceTimersByTimeAsync(10)
}

test('nothing is asked for a new version while something else than the server answers', async () => {
  answer = page
  void keepOffline()
  await vi.advanceTimersByTimeAsync(10)
  expect(register, 'the browser asks by itself for the one it has').not.toHaveBeenCalled()
  for (let times = 0; times < 14; times++) {
    await looked()
    await vi.advanceTimersByTimeAsync(60_000)
  }
  expect(asked).toEqual(['/sw.js'])
  expect(known!.update).not.toHaveBeenCalled()
  answer = () => new Response('self', { headers: { 'Content-Type': 'text/javascript' } })
  await vi.advanceTimersByTimeAsync(60_000)
  await looked()
  expect(known!.update).toHaveBeenCalledOnce()
})

test('a site that is not kept yet is once the server answers', async () => {
  known = undefined
  answer = page
  const tell = pace.begin(new AbortController().signal, true)
  if (typeof tell === 'function') tell('another')
  void keepOffline()
  await vi.advanceTimersByTimeAsync(14 * 60_000)
  expect(register).not.toHaveBeenCalled()
  await vi.advanceTimersByTimeAsync(2 * 60_000)
  expect(register).toHaveBeenCalledOnce()
})
