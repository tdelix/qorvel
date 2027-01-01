import { createHash, randomBytes } from 'node:crypto'
import { expect } from '@playwright/test'
import { withBuiltPage } from '../tests/built-page.ts'
import { screens, test } from '../tests/checks.ts'
import { group, line } from '../tests/list/in-page.ts'
import { actOn, openPage } from '../tests/page-actions.ts'
import type { Actions } from '../tests/vault/page.tsx'
import { withRealServer } from './real-server.ts'

// What Chromium itself writes of an answer that is lost, and of a journal that the storage did not begin.
test.use({ locale: 'fr-BE', expectedProblem: /^Failed to load resource: (net::ERR_|the server responded with a status of 400 )/ })

const act = actOn<Actions>()
const vault = '0b'.repeat(16)

test('a new group that is taken back without the network is of no device once both have left', async ({ page, context }) => {
  test.setTimeout(120_000)
  await withRealServer(async ({ api, creationCode }) => {
    await withBuiltPage(
      page,
      'tests/vault',
      async (address) => {
        // With the room for the groups beside the channels.
        await page.setViewportSize({ width: 1280, height: 800 })
        await openPage(page, address + screens.list)
        await act(page, 'join', { wrote: { tv: 1 }, sources: [{ name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux'] }] })
        const keyring = Buffer.from(await act(page, 'keyring'), 'hex').toString('base64url')
        const recoveryTokenHash = createHash('sha256').update(randomBytes(32)).digest('base64url')
        const created = await fetch(`${address}/api/v1/vaults`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'X-QorveL-Creation-Code': creationCode },
          body: JSON.stringify({ vault, device: 'd1'.repeat(16), recoveryTokenHash, keyring }),
        })
        const { deviceToken } = (await created.json()) as { deviceToken: string }
        await act(page, 'openLists')
        const menu = line(page, 'Fictive Une').locator('.open')
        await expect(menu).toBeVisible()
        await act(page, 'open', Buffer.from(deviceToken, 'base64url').toString('hex'))
        await expect.poll(() => act(page, 'waiting')).toBe(0)

        await context.setOffline(true)
        await menu.click()
        await page.getByRole('dialog').getByRole('button', { name: 'Nouveau groupe avec cette chaîne' }).click()
        await page.getByRole('textbox').fill('Soir')
        await page.keyboard.press('Enter')
        await expect(group(page, 'Soir')).toBeVisible()
        await page.locator('.told').getByRole('button', { name: 'Annuler' }).click()
        await expect(page.locator('.told')).toHaveText('Annulé')
        await expect(group(page, 'Soir')).toHaveCount(0)
        expect(await act(page, 'waiting')).toBe(2)

        await context.setOffline(false)
        await expect.poll(() => act(page, 'waiting')).toBe(0)
        const answer = await fetch(`${address}/api/v1/vaults/${vault}/entries`, { headers: { Authorization: `Bearer ${deviceToken}` } })
        const { entries } = (await answer.json()) as { entries: string[] }
        const records = (await act(page, 'read', entries.map((entry) => Buffer.from(entry, 'base64url').toString('hex')))) as { record: string; field?: string; value?: unknown; clock: string }[]
        const names = records.filter(({ record, field }) => record.startsWith('personal_group/') && field === 'name').sort((one, other) => (one.clock < other.clock ? -1 : 1))
        expect(names.map(({ value }) => value ?? null)).toEqual(['Soir', null])
        await expect(group(page, 'Soir')).toHaveCount(0)
      },
      api,
    )
  })
})
