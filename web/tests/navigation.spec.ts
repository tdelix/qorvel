import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { choose, expectAccessible, expectToFit, openScreen, screenNames, test } from './checks.ts'

test.use({ locale: 'fr-BE' })

const nav = (page: Page) => page.getByRole('navigation')
const field = (page: Page) => page.getByRole('searchbox')

test('four icons at the bottom lead to the four parts', async ({ page }) => {
  await page.goto('/')
  await expect(nav(page).getByRole('link')).toHaveText(['Accueil', 'Liste', 'Recherche', 'Gérer'])
  for (const link of await nav(page).getByRole('link').all()) {
    const box = await link.boundingBox()
    expect(box?.width).toBeGreaterThanOrEqual(48)
    expect(box?.height).toBeGreaterThanOrEqual(48)
  }
  for (const name of ['Liste', 'Gérer', 'Accueil']) {
    await nav(page).getByRole('link', { name }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText(name)
    await expect(nav(page).getByRole('link', { name })).toHaveAttribute('aria-current', 'page')
    await expect(nav(page).locator('[aria-current]')).toHaveCount(1)
  }
})

test('Search opens its field above the icons, ready to type, and the cross closes it', async ({ page }) => {
  await page.goto('/#/list')
  await expect(field(page)).toBeHidden()
  // Phones open the keyboard only when the field takes the focus within the tap itself, not a moment later.
  const focusedWithinTheTap = await nav(page).getByRole('link', { name: 'Recherche' }).evaluate((link: HTMLElement) => {
    link.click()
    return document.activeElement?.getAttribute('type')
  })
  expect(focusedWithinTheTap).toBe('search')
  await expect(field(page)).toBeInViewport()
  const [bar, icons] = [await field(page).boundingBox(), await nav(page).boundingBox()]
  expect(bar!.y + bar!.height).toBeLessThanOrEqual(icons!.y)

  await page.keyboard.type('meteo')
  await expect(field(page)).toHaveValue('meteo')
  await page.getByRole('button', { name: 'Fermer la recherche' }).click()
  await expect(field(page)).toBeHidden()
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Liste')

  await nav(page).getByRole('link', { name: 'Recherche' }).click()
  await expect(field(page)).toHaveValue('')
  await page.goBack()
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Liste')

  // The way back survives a detour and a reload.
  await nav(page).getByRole('link', { name: 'Recherche' }).click()
  await nav(page).getByRole('link', { name: 'Gérer' }).click()
  await page.goBack()
  await page.reload()
  await page.getByRole('button', { name: 'Fermer la recherche' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Liste')
  expect(new URL(page.url()).hash).toBe('#/list')
})

test('the theme and the language are under Manage, Settings', async ({ page }) => {
  await page.goto('/')
  await nav(page).getByRole('link', { name: 'Gérer' }).click()
  await page.getByRole('link', { name: 'Réglages' }).click()
  await page.getByRole('link', { name: 'Apparence du site' }).click()
  await page.getByRole('button', { name: 'Clair' }).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
  await page.getByRole('link', { name: 'Retour' }).click()
  await page.getByRole('link', { name: 'Langue du site' }).click()
  await page.getByRole('button', { name: 'Español' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Idioma del sitio')
})

for (const theme of ['dark', 'light']) {
  test(`every screen, ${theme}: as validated, accessible, nothing wider than the phone`, async ({ page }) => {
    await page.goto('/')
    await choose(page, 'theme', theme)
    for (const name of screenNames) {
      await openScreen(page, name)
      await expect(page).toHaveScreenshot(`${name}-${theme}.png`)
      await expectAccessible(page, name)
      await expectToFit(page, name)
    }
  })
}

for (const language of languages) {
  test(`${language}: no text is cut`, async ({ page }) => {
    await page.goto('/')
    await choose(page, 'language', language)
    for (const name of screenNames) {
      await openScreen(page, name)
      await expect(page.locator('html')).toHaveAttribute('lang', language)
      await expectToFit(page, name)
    }
  })
}
