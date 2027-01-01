import { expect } from '@playwright/test'
import { test } from './checks.ts'

test.use({ locale: 'fr-BE' })

test('the language changes without loading the page again', async ({ page }) => {
  await page.goto('/#/manage/settings/language')
  await expect(page.locator('html')).toHaveAttribute('lang', 'fr')
  // Where the languages had a page of their own, a link that somebody kept leads to the settings.
  await expect(page).toHaveURL(/#\/manage\/settings$/)
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Réglages')

  let loads = 0
  page.on('load', () => loads++)
  await page.getByRole('button', { name: 'Deutsch' }).click()
  await expect(page.locator('html')).toHaveAttribute('lang', 'de')
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Einstellungen')
  await expect(page.getByRole('button', { name: 'Deutsch' })).toHaveAttribute('aria-pressed', 'true')
  expect(loads).toBe(0)

  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('lang', 'de')
})
