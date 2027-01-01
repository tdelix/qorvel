// @vitest-environment happy-dom
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { chosenHere, keepProfile } from '../list/profile-choice.ts'
import { emptyOverlay, FieldWrite, type Overlay } from '../shared/shared.mjs'
import { askingNow, followVisit, isFollowing, isOpened, isPassFor, isShut, knowPin, lockNow, openProfile, openVisit, passFor, tryPin, unlock, WaitsForPin, writeGesture } from './lock.ts'
import { keptPin } from './pin.ts'
import { detailsOf } from './profile-detail.ts'
import { waitLeft } from './tries.ts'

const state = vi.hoisted(() => ({ now: null as unknown }))
vi.mock('../journal-store.ts', () => ({
  sharedState: async () => state.now,
  writeGesture: async (make: (state: unknown) => unknown) => {
    const changes = make(state.now)
    return changes && { changes }
  },
}))

const minute = 60_000
const pins = { A: await keptPin('1111'), B: await keptPin('2222'), K: await keptPin('3333') }
/** `ids` of `A`, `B`, adults, and `K`, a child, each with its PIN. */
const household = (...ids: (keyof typeof pins)[]): Overlay =>
  emptyOverlay().mergedWith(
    ids.flatMap((id, at) =>
      Object.entries({ name: id, created_at: at + 1, is_child: id === 'K' ? 1 : 0, pin_hash: pins[id].hash, pin_salt: pins[id].salt }).map(([field, value]) => new FieldWrite(`profile/${id}`, field, value, '000000000000010:0000000000:tv')),
    ),
    [],
  )
let end = () => {}

beforeEach(() => {
  localStorage.clear()
  sessionStorage.clear()
  lockNow()
  state.now = household('A', 'B', 'K')
})
afterEach(() => {
  end()
  end = () => {}
  vi.useRealTimers()
})

test('a visit ends ten minutes after the last touch, though the page is in sight', () => {
  vi.useFakeTimers({ now: 0 })
  end = followVisit()
  openVisit()
  vi.advanceTimersByTime(9 * minute)
  document.dispatchEvent(new Event('keydown'))
  vi.advanceTimersByTime(9 * minute)
  expect(isOpened.value).toBe(true)
  vi.advanceTimersByTime(2 * minute)
  expect(isOpened.value).toBe(false)
})

test('the touch that comes after a sleep finds the visit over', () => {
  vi.useFakeTimers({ now: 0 })
  end = followVisit()
  openVisit()
  vi.setSystemTime(11 * minute)
  document.dispatchEvent(new Event('pointerdown'))
  expect(isOpened.value).toBe(false)
})

test('a visit ends when a child is chosen, not when an adult is', async () => {
  end = followVisit()
  openVisit()
  keepProfile('A')
  await new Promise((done) => setTimeout(done, 20))
  expect(isOpened.value).toBe(true)
  keepProfile('K')
  await vi.waitFor(() => expect(isOpened.value).toBe(false))
})

/** What is asked for, once it is. */
const asked = async () => {
  await vi.waitFor(() => expect(askingNow.value).not.toBeNull())
  return askingNow.value!
}

test('one PIN alone is asked for, and is worth what it is of', async () => {
  const given = passFor('A', 'deletion')
  const { of, answer } = await asked()
  expect(of!.map(({ id }) => id)).toEqual(['A'])
  for (const wrong of ['2222', '3333']) expect((await tryPin(wrong, of)).kind).toBe('wrong')
  const tried = await tryPin('1111', of)
  if (tried.kind !== 'right') throw new Error('refused')
  answer(true, tried.pass)
  const pass = (await given)!
  expect(isOpened.value).toBe(true)
  const now = household('A', 'B', 'K')
  expect([isPassFor(now, 'A', 'deletion', pass), isPassFor(now, 'B', 'deletion', pass), isPassFor(now, 'B', 'pin', pass)]).toEqual([true, false, true])
  expect(await passFor('A', 'deletion', pass)).toBe(pass)
  // Worth nothing in another visit.
  lockNow()
  expect(isPassFor(now, 'A', 'deletion', pass)).toBe(false)
})

test('without a child, the PIN of a profile opens nothing else', async () => {
  state.now = household('A', 'B')
  const given = passFor('A', 'noPin')
  const { of, answer } = await asked()
  const tried = await tryPin('1111', of)
  if (tried.kind !== 'right') throw new Error('refused')
  answer(true, tried.pass)
  expect(await given).not.toBeNull()
  expect(isOpened.value).toBe(false)
})

test('a child who gives its own PIN gets no free try at that of an adult', async () => {
  for (let tries = 0; tries < 4; tries++) await tryPin('0000', null)
  expect((await tryPin('3333', null)).kind).toBe('right')
  expect(waitLeft(Date.now())).toBe(0)
  expect(await tryPin('0000', null)).toMatchObject({ kind: 'wrong', millis: minute })
})

test('where the PIN of a child alone is given, the wrong ones are forgotten after a day without any', async () => {
  vi.useFakeTimers({ now: 0, toFake: ['Date'] })
  for (let tries = 0; tries < 4; tries++) await tryPin('0000', null)
  vi.setSystemTime(24 * 60 * minute - 1)
  expect((await tryPin('3333', null)).kind).toBe('right')
  vi.setSystemTime(24 * 60 * minute)
  expect(await tryPin('0000', null)).toMatchObject({ kind: 'wrong', millis: 0 })
})

/** `P`, an adult without a PIN, with those of `ids`. */
const withParents = (...ids: (keyof typeof pins)[]) => household(...ids).mergedWith(Object.entries({ name: 'P', created_at: 9 }).map(([field, value]) => new FieldWrite('profile/P', field, value, '000000000000010:0000000000:tv')), [])
/** Types `pin` in the sheet that is open, and what it is of. */
const type = async (pin: string): Promise<string[]> => {
  const { of, answer } = await asked()
  const tried = await tryPin(pin, of)
  if (tried.kind !== 'right') throw new Error('refused')
  answer(true, tried.pass)
  return of!.map(({ id }) => id)
}

test('the profile of an adult is shut until its own PIN is given, and again in the next visit', async () => {
  const now = household('A', 'B', 'K')
  const shut = () => ['A', 'B', 'K', 'gone'].map((id) => isShut(now, id))
  expect(shut()).toEqual([true, true, false, false])
  const unlocked = unlock('A')
  const { of } = await asked()
  for (const wrong of ['2222', '3333']) expect((await tryPin(wrong, of)).kind).toBe('wrong')
  expect(await type('1111')).toEqual(['A'])
  expect(await unlocked).toBe(true)
  expect(shut()).toEqual([false, true, false, false])
  expect(await unlock('A'), 'once per visit').toBe(true)
  lockNow()
  expect(shut()).toEqual([true, true, false, false])
})

test('to give the PIN of a child opens no profile of an adult', async () => {
  openVisit()
  const given = passFor('K', 'deletion')
  expect(await type('3333')).toEqual(['K'])
  await given
  expect(isShut(household('A', 'K'), 'A')).toBe(true)
})

test('a PIN that was made here is known, another one made elsewhere is not', () => {
  knowPin(household('A', 'B'), pins.A)
  expect(isShut(household('A', 'B'), 'A')).toBe(false)
  const changed = household('A', 'B').mergedWith([new FieldWrite('profile/A', 'pin_hash', pins.B.hash, '000000000000011:0000000000:tv'), new FieldWrite('profile/A', 'pin_salt', pins.B.salt, '000000000000011:0000000000:tv')], [])
  expect(isShut(changed, 'A')).toBe(true)
})

test('a child is left with its PIN, or that of any adult; what is refused changes nothing', async () => {
  state.now = withParents('A', 'K')
  keepProfile('K')
  const refused = openProfile('P')
  expect((await asked()).why).toBe('leave')
  askingNow.value!.answer(false)
  expect(await refused).toBe(false)
  expect([chosenHere.value, localStorage.getItem('qorvel.profile')]).toEqual(['K', 'K'])
  for (const pin of ['3333', '1111']) {
    const left = openProfile('P')
    expect((await type(pin)).sort()).toEqual(['A', 'K'])
    expect(await left).toBe(true)
    expect(chosenHere.value).toBe('P')
    // Going back to the child asks for nothing, and ends the visit.
    expect(await openProfile('K')).toBe(true)
    expect([chosenHere.value, isOpened.value]).toEqual(['K', false])
  }
})

test('from a child to an adult who has a PIN, that one alone', async () => {
  keepProfile('K')
  const opened = openProfile('A')
  expect((await asked()).why).toBe('open')
  expect(await type('1111')).toEqual(['A'])
  expect(await opened).toBe(true)
  expect(chosenHere.value).toBe('A')
})

test('from an adult to another one that has no PIN, nothing is asked for, though the first is shut', async () => {
  state.now = withParents('A', 'K')
  keepProfile('A')
  expect(await openProfile('P')).toBe(true)
  expect(chosenHere.value).toBe('P')
})

test('two profiles asked for at once wait for each other', async () => {
  const [one, other] = [unlock('A'), unlock('B')]
  expect(await type('1111')).toEqual(['A'])
  expect(await one).toBe(true)
  await vi.waitFor(() => expect(askingNow.value?.of?.[0]?.id).toBe('B'))
  askingNow.value!.answer(false)
  expect(await other).toBe(false)
})

test('the child that another page of this browser was given to is taken, an adult is not', async () => {
  end = followVisit()
  keepProfile('A')
  const elsewhere = (id: string) => {
    localStorage.setItem('qorvel.profile', id)
    window.dispatchEvent(new StorageEvent('storage', { key: 'qorvel.profile' }))
  }
  openVisit()
  elsewhere('K')
  await vi.waitFor(() => expect(chosenHere.value).toBe('K'))
  expect(isOpened.value).toBe(false)
  elsewhere('B')
  await new Promise((done) => setTimeout(done, 20))
  expect(chosenHere.value).toBe('K')
})

test('a page that is read again on an adult takes the child that the browser was given to meanwhile, and shows nothing before', async () => {
  keepProfile('A')
  localStorage.setItem('qorvel.profile', 'K')
  end = followVisit()
  expect(isFollowing.value).toBe(true)
  await vi.waitFor(() => expect(isFollowing.value).toBe(false))
  expect(chosenHere.value).toBe('K')
})

test('a page that is read again stays on its adult when the browser is on another one', async () => {
  keepProfile('A')
  localStorage.setItem('qorvel.profile', 'B')
  end = followVisit()
  await vi.waitFor(() => expect(isFollowing.value).toBe(false))
  expect(chosenHere.value).toBe('A')
  // Known for one of an adult: nothing goes out of sight when the page comes back.
  window.dispatchEvent(new Event('pageshow'))
  expect(isFollowing.value).toBe(false)
})

test('a page that comes back shows nothing before it is known whom the browser was given to', async () => {
  keepProfile('A')
  end = followVisit()
  expect(isFollowing.value).toBe(false)
  localStorage.setItem('qorvel.profile', 'K')
  window.dispatchEvent(new Event('pageshow'))
  expect(isFollowing.value).toBe(true)
  await vi.waitFor(() => expect(isFollowing.value).toBe(false))
  expect(chosenHere.value).toBe('K')
})

test('the PIN of an adult that is given for a change on the profile of a child opens the visit, and not that adult', async () => {
  keepProfile('K')
  const written = writeGesture(() => [{ record: 'source/s', field: 'name', value: 'x' }])
  const { of, answer } = await asked()
  const tried = await tryPin('1111', of)
  if (tried.kind !== 'right') throw new Error('refused')
  answer(true, tried.pass)
  expect(await written).not.toBeNull()
  expect([isOpened.value, isShut(household('A', 'K'), 'A')]).toEqual([true, true])
})

test('a child is asked for no PIN when there is no making it any more, and is when it is held back from it', async () => {
  keepProfile('K')
  expect(await writeGesture(() => null)).toBeNull()
  expect(askingNow.value).toBeNull()
  const written = writeGesture(() => {
    if (!isOpened.value) throw new WaitsForPin()
    return []
  })
  await asked()
  askingNow.value!.answer(false)
  await expect(written).rejects.toThrow('no PIN was given')
})

test('a PIN that comes after the visit was ended is worth nothing', async () => {
  const unlocked = unlock('A')
  const { of, answer } = await asked()
  const tried = await tryPin('1111', of)
  if (tried.kind !== 'right') throw new Error('refused')
  lockNow()
  answer(true, tried.pass)
  expect(await unlocked).toBe(false)
  expect([isOpened.value, isShut(household('A', 'K'), 'A')]).toEqual([false, true])
})

test('the wrong tries at one profile make no other one wait', async () => {
  const [A, B] = detailsOf(household('A', 'B'))
  for (let tries = 0; tries < 5; tries++) await tryPin('0000', [A!])
  expect((await tryPin('1111', [A!])).kind).toBe('waiting')
  expect((await tryPin('2222', [B!])).kind).toBe('right')
  expect((await tryPin('1111', [A!])).kind, 'as long as before').toBe('waiting')
})
