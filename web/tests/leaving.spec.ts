import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import type { Actions } from './journal/page.ts'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
const nothing = { device: 0, files: 0, indexes: 0, seen: 0, sent: 0, waiting: 0 }
const everything = { device: 6, files: 1, indexes: 1, seen: 0, sent: 1, waiting: 2 }

/** A page whose browser keeps a whole vault, and what opens another tab of it. */
const withVault = (page: Page, use: (openTab: () => Promise<Page>) => Promise<void>) =>
  withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    await act(page, 'fill')
    expect(await act(page, 'sizes')).toEqual(everything)
    await use(async () => {
      const other = await page.context().newPage()
      await openPage(other, address)
      return other
    })
  })

test('what is lost is told before, and nothing is erased that was not', async ({ page }) => {
  await withVault(page, async (openTab) => {
    const other = await openTab()
    expect(await act(page, 'unsent')).toMatchObject({ counters: [2, 3], records: [{ record: 'r2' }, { record: 'r3' }, { record: 'source_file/s' }] })
    await expect(act(page, 'leave', [])).rejects.toThrow('MoreUnsent')
    await act(other, 'write', 4)
    await expect(act(page, 'leave', [2, 3]), 'another tab wrote since').rejects.toThrow('MoreUnsent')
    expect(await act(page, 'sizes')).toEqual({ ...everything, waiting: 3 })
    // One of them was sent since: that is less to lose.
    await act(page, 'leave', [1, 2, 3, 4])
    expect(await act(page, 'sizes')).toEqual(nothing)
    expect(await act(page, 'unsent')).toEqual({ counters: [], records: [] })
    expect(await act(page, 'hasKeys')).toBe(false)
  })
})

test('a leaving cut at any step erased all or nothing', async ({ page }) => {
  await withVault(page, async () => {
    let at = 1
    for (; await act(page, 'leaveCutAt', at); at++) expect(await act(page, 'sizes'), `cut at the step ${at}`).toEqual(everything)
    expect(at).toBe(8)
    expect(await act(page, 'sizes')).toEqual(nothing)
  })
})

test('a tab closed while it leaves erased all or nothing', async ({ page }) => {
  test.setTimeout(60_000)
  await withVault(page, async (openTab) => {
    const ends = new Set<string>()
    for (let wait = 0; wait < 12; wait++) {
      await act(page, 'fill')
      const leaving = await openTab()
      await leaving.evaluate((wait) => {
        const { actions } = window as unknown as { actions: Actions }
        void actions.leave([1, 2, 3])
        const end = performance.now() + wait
        return new Promise<void>((resolve) => setTimeout(resolve, Math.max(0, end - performance.now())))
      }, wait)
      await leaving.close()
      const sizes = await act(page, 'sizes')
      expect([nothing, everything], `closed after ${wait} ms`).toContainEqual(sizes)
      ends.add(JSON.stringify(sizes))
    }
    expect(ends, 'the last ones had time to end').toContain(JSON.stringify(nothing))
  })
})

for (const during of ['keyring', 'readSince', 'append'] as const) {
  test(`a tab in the middle of an exchange, at ${during}, writes nothing once another one left`, async ({ page }) => {
    await withVault(page, async (openTab) => {
      const other = await openTab()
      await act(other, 'exchangeStopped', during)
      await act(page, 'leave', [2, 3])
      const end = await act(other, 'goOn')
      expect(await act(page, 'sizes')).toEqual(nothing)
      expect(end).toBe('no keyring is kept')
      await expect(act(other, 'write', 5)).rejects.toThrow('no keyring is kept')
      expect(await act(page, 'sizes')).toEqual(nothing)
    })
  })
}

test('neither a position to forget nor a pairing that ends brings anything back', async ({ page }) => {
  await withVault(page, async () => {
    expect(await act(page, 'exchangePositionUnknown')).toBe('no keyring is kept')
    expect(await act(page, 'sizes')).toEqual(nothing)
    await act(page, 'fill')
    expect(await act(page, 'keepAfterLeaving')).toBe('the keys of this device are gone')
    expect(await act(page, 'sizes')).toEqual(nothing)
  })
})

test('a vault that does not open any more can be left too, with how much is lost', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'spoil')
    expect(await act(page, 'unsent')).toEqual({ counters: [2, 3], records: null })
    await act(page, 'leave', [2, 3])
    expect(await act(page, 'sizes')).toEqual(nothing)
  })
})
