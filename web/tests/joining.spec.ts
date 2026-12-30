import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import { firstKeyring, member, words } from './crypto/household.ts'
import type { Actions } from './joining/page.ts'
import { actOn, openPage } from './page-actions.ts'
import { Tv } from './tv.ts'

const act = actOn<Actions>()

// What Chromium itself writes for a refusal.
test.use({ expectedProblem: /^Failed to load resource/ })

async function withTv(page: Page, use: (tv: Tv, address: string) => Promise<void>): Promise<void> {
  let origin = ''
  const tv = await Tv.of(() => origin)
  const start = async (address: string) => {
    origin = address
    await openPage(page, address)
    await use(tv, address)
  }
  await withBuiltPage(page, 'tests/joining', start, tv.api)
}

test('a browser that met the TV under the same digits is of its vault once it was let in', async ({ page }) => {
  await withTv(page, async (tv) => {
    expect(await act(page, 'meet', tv.showCode())).toBe(tv.code)
    await tv.letIn()
    expect(await act(page, 'join')).toBeNull()
    expect(await act(page, 'versions')).toEqual([2])
    expect(await act(page, 'isSecretOpen')).toBe(false)
  })
})

test('a code of another origin has nothing asked and nothing written, and its secret is wiped', async ({ page }) => {
  await withTv(page, async (tv, address) => {
    for (const origin of ['https://vault.example.org', address.replace('127.0.0.1', 'localhost'), address.replace(/\d+$/, '1')]) {
      expect(await act(page, 'meet', tv.showCode(origin))).toBe('otherOrigin')
      expect(await act(page, 'isSecretOpen')).toBe(false)
    }
    expect(tv.asked).toEqual([])
    expect(await page.evaluate(() => indexedDB.databases())).toEqual([])
  })
})

test('while a tab pairs, another one takes neither its place nor its keys, until it is over', async ({ page, context }) => {
  await withTv(page, async (tv, address) => {
    await act(page, 'meet', tv.showCode())
    const other = await context.newPage()
    await openPage(other, address)
    const [asked, code] = [tv.asked.length, tv.code]
    expect(await act(other, 'meet', tv.showCode())).toBe('busy')
    expect(tv.asked).toHaveLength(asked)
    tv.showAgain()
    expect(tv.code).toBe(code)
    await tv.letIn()
    expect(await act(page, 'join')).toBeNull()
    expect(await act(other, 'meet', tv.showCode())).toBe('hasVault')
    await other.close()
  })
})

test('a tab that closes lets another one pair', async ({ page, context }) => {
  await withTv(page, async (tv, address) => {
    const other = await context.newPage()
    await openPage(other, address)
    await act(other, 'meet', tv.showCode())
    await other.close()
    await expect.poll(() => act(page, 'meet', tv.showCode())).toMatch(/^\d{6}$/)
  })
})

test('a token that leads to no vault, or to one that cannot be kept, is good for nothing at once', async ({ page }) => {
  await withTv(page, async (tv) => {
    tv.instead = await firstKeyring([member('2')], words('2'))
    await act(page, 'meet', tv.showCode())
    await tv.letIn()
    expect(await act(page, 'join')).toBe('notTheVault')
    await expect.poll(() => tv.tokens).toBe(0)
    tv.instead = null
    await act(page, 'fillDisk')
    await act(page, 'meet', tv.showCode())
    await tv.letIn()
    expect(await act(page, 'join')).toBe('notKept')
    await expect.poll(() => tv.tokens).toBe(0)
    expect(await act(page, 'versions')).toEqual([])
  })
})

test('a try that was cut is made again with other keys, which the TV takes', async ({ page }) => {
  await withTv(page, async (tv) => {
    await act(page, 'meet', tv.showCode())
    await tv.letIn()
    await page.reload()
    await page.waitForFunction(() => 'actions' in window)
    await act(page, 'meet', tv.showCode())
    await tv.letIn()
    expect(await act(page, 'join')).toBeNull()
    expect(tv.devices).toHaveLength(3)
    // The place that the first one left behind is to go.
    expect(await act(page, 'pending')).toEqual([tv.identifiers[1]])
    expect(await act(page, 'names')).not.toContain('joinTries')
  })
})

test('after a short code, there is no vault without a yes', async ({ page }) => {
  await withTv(page, async (tv) => {
    expect(await act(page, 'meet', tv.showShortCode())).toBe(tv.code)
    await tv.letIn()
    expect(await act(page, 'join')).toBe('the user has not said yes on this device')
    expect(tv.asked).not.toContain('POST /pairing/enrolment')
  })
})

test('a refusal and a user who leaves close the mailbox', async ({ page }) => {
  await withTv(page, async (tv) => {
    for (const end of ['refuse', 'leave'] as const) {
      await act(page, 'meet', tv.showCode())
      await act(page, end)
      await expect.poll(() => tv.isOver).toBe(true)
    }
  })
})

test('whoever leaves under the digits, or lets the time go by, can begin again', async ({ page }) => {
  await withTv(page, async (tv) => {
    for (const isLate of [false, true]) {
      if (isLate) await act(page, 'shortenLife', 1_000)
      await act(page, 'meet', tv.showCode())
      if (!isLate) await act(page, 'leave')
      await expect.poll(() => tv.isOver).toBe(true)
      if (isLate) expect(await act(page, 'join')).toBe('over')
      await act(page, 'shortenLife', null)
      expect(await act(page, 'meet', tv.showCode())).toBe(tv.code)
      await act(page, 'refuse')
    }
  })
})
