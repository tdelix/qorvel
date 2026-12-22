import { expect, type Page } from '@playwright/test'
import { focused, open, openScreen, screenNames, tabTo, test } from './checks.ts'

test.use({ locale: 'fr-BE' })

const title = (page: Page) => page.getByRole('heading', { level: 1 })

test('Tab reaches every action of every screen, in the order of the page, and shows where it is', async ({ page }) => {
  for (const name of screenNames) {
    await openScreen(page, name)
    const actions = await page.evaluate(() =>
      [...document.querySelectorAll('*')].flatMap((element, index) => (element.matches('a, button, input, select, textarea, [tabindex="0"]') && element.checkVisibility() ? [index] : [])),
    )
    expect(actions.length, name).toBeGreaterThan(0)
    const reached: number[] = []
    for (let presses = 0; presses < actions.length; presses++) {
      await page.keyboard.press('Tab')
      const now = await focused(page)
      expect(now, name).toMatchObject({ isSeen: true })
      reached.push(now!.index)
    }
    expect(reached, name).toEqual(actions)
  }
})

test('the whole site is used without touching the screen', async ({ page }) => {
  await open(page, '/')
  await tabTo(page, 'Gérer')
  await page.keyboard.press('Enter')
  await expect(title(page)).toHaveText('Gérer')
  await tabTo(page, 'Réglages')
  await page.keyboard.press('Enter')
  await expect(title(page)).toHaveText('Réglages')
  // The reading starts again at the title of the new screen, not at the bottom of the page.
  await expect(title(page)).toBeFocused()

  await tabTo(page, 'CouleursSombre')
  await page.keyboard.press('Enter')
  await tabTo(page, 'Clair')
  await page.keyboard.press('Space')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
  await tabTo(page, 'Retour')
  await page.keyboard.press('Enter')
  await expect(title(page)).toHaveText('Réglages')

  await tabTo(page, 'Recherche')
  await page.keyboard.press('Enter')
  await expect(page.getByRole('searchbox')).toBeFocused()
  await page.keyboard.type('meteo')
  await expect(page.getByRole('main').getByRole('status')).toHaveText('Aucun résultat')
  await tabTo(page, 'Fermer la recherche')
  await page.keyboard.press('Enter')
  await expect(title(page)).toHaveText('Réglages')
  // The focus stays in the page: the field it was in is gone.
  await expect(title(page)).toBeFocused()

  await tabTo(page, 'LangueFrançais')
  await page.keyboard.press('Enter')
  await tabTo(page, 'Deutsch')
  await page.keyboard.press('Space')
  await expect(title(page)).toHaveText('Sprache')
})
