import { expect } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import type { Actions } from './journal/page.ts'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()

for (const [scene, title, counters] of [
  ['answerLost', 'the vault key changed after an answer was lost', [1, 2]],
  ['keyChanged', 'the vault key changed while entries waited', [1, 2, 3]],
  ['branchLost', 'another branch won over the one this device wrote on', [1, 2, 3, 4]],
  ['branchLostAgain', 'a third branch won over the second', [1, 2, 3, 4]],
  ['furtherBranchLost', 'a branch lost after another one that had gone further', [1, 2]],
] as const) {
  test(`${title}: wherever the exchange is cut, the next one ends with each entry there once`, async ({ page }) => {
    test.setTimeout(120_000)
    await withBuiltPage(page, 'tests/journal', async (address) => {
      await openPage(page, address)
      const read = counters.map((counter) => [counter, `r${counter}`])
      let at = 1
      for (let isCut = true; isCut; at++) {
        const end = await act(page, 'cutAt', scene, at)
        isCut = end.isCut
        expect(end, `cut at the step ${at}`).toEqual({ isCut, issue: null, isDone: true, read, isKeyringKept: true, waiting: 0, repeated: 0, isStateWhole: true })
      }
      // Fewer would mean that the steps are not counted.
      expect(at).toBeGreaterThan(20)
    })
  })
}

test('tabs that write and exchange at once lose nothing', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    for (let time = 0; time < 5; time++) {
      const { failed, read, ...end } = await act(page, 'allAtOnce')
      expect(end).toMatchObject({ isKeyringKept: true, waiting: 0, isStateWhole: true })
      expect(read.map(([counter]) => counter)).toEqual([1, 2, 3, 4, 5, 6, 7, 8])
      expect(failed).toEqual([])
    }
  })
})

test('an entry written while the others are sealed again is not left under a key given up', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    const read = [1, 2, 3, 4, 5].map((counter) => [counter, `r${counter}`])
    expect(await act(page, 'writtenMeanwhile')).toEqual({ read, isKeyringKept: true, waiting: 0, repeated: 0, isStateWhole: true })
  })
})

test('a page that comes late changes nothing', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'latePages')).toEqual({ kept: 'moved', refusal: 'KeyringMoved', isPositionKept: true })
  })
})

test('gestures made at once in two tabs are all kept, each under its number', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    await act(page, 'start')
    const other = await page.context().newPage()
    await openPage(other, address)
    expect(await Promise.all([act(page, 'writeMany', 1, 25), act(other, 'writeMany', 26, 25)])).toEqual([0, 0])
    expect((await act(page, 'unsent')).counters).toEqual(Array.from({ length: 50 }, (_, index) => index + 1))
  })
})

test('an exchange goes on when another tab takes the next keyring as it starts', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'keyringMoved')).toMatchObject({ read: [[1, 'r1']], isKeyringKept: true, waiting: 0 })
  })
})

test('an entry that the storage changed is sent again under another name, and its right copy stays', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'altered')).toMatchObject({ read: [[1, 'r1']], isKeyringKept: true, waiting: 0 })
  })
})

test('a storage of another vault than the one that is kept is asked nothing', async ({ page }) => {
  await withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    expect(await act(page, 'exchangeOfAnother')).toEqual({ answer: 'this storage is of another vault', asked: 0, waiting: 1 })
  })
})
