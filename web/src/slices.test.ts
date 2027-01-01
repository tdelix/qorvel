import { expect, test } from 'vitest'
import { inSlices } from './slices.ts'

test('everything is given, in its order, with the page free in between', async () => {
  const all = Array.from({ length: 40 }, (_, at) => at)
  const given: number[] = []
  let freed = 0
  const beat = setInterval(() => freed++)
  const take = (one: number) => {
    const until = performance.now() + 1
    while (performance.now() < until);
    given.push(one)
  }
  expect(await inSlices(all, take, () => false)).toBe(true)
  clearInterval(beat)
  expect(given).toEqual(all)
  expect(freed).toBeGreaterThan(0)
})

test('it ends at the next pause once nobody waits for it', async () => {
  let given = 0
  const endless = (function* () {
    for (;;) yield 0
  })()
  expect(await inSlices(endless, () => given++, () => true)).toBe(false)
  expect(given).toBeGreaterThan(0)
})
