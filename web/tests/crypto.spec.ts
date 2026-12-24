import { expect } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'

test('a browser gives the results of the shared vectors, under the policy of the server', async ({ page }) => {
  await withBuiltPage(page, 'tests/crypto', async (address) => {
    await page.goto(address)
    await page.waitForFunction(() => 'play' in window)
    expect(await page.evaluate(() => (window as unknown as { count: number }).count)).toBeGreaterThan(10)
    expect(await page.evaluate(() => (window as unknown as { play(): Promise<string[]> }).play())).toEqual([])
  })
})
