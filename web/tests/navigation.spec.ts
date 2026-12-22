import AxeBuilder from '@axe-core/playwright'
import { expect, test, type Page } from '@playwright/test'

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
  await page.getByRole('link', { name: 'Couleurs' }).click()
  await page.getByRole('button', { name: 'Clair' }).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
  await page.getByRole('link', { name: 'Retour' }).click()
  await page.getByRole('link', { name: 'Langue' }).click()
  await page.getByRole('button', { name: 'Español' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Idioma')
})

const screens = { home: '/', list: '/#/list', search: '/#/search', manage: '/#/manage', settings: '/#/manage/settings', language: '/#/manage/settings/language', colours: '/#/manage/settings/colours' }

for (const theme of ['dark', 'light']) {
  test(`every screen, ${theme}: as validated, accessible, nothing wider than the phone`, async ({ page }) => {
    await page.addInitScript((name) => localStorage.setItem('qorvel.theme', name), theme)
    for (const [name, address] of Object.entries(screens)) {
      await page.goto('about:blank')
      await page.goto(address)
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
      await page.evaluate(() => document.fonts.ready)
      await expect(page).toHaveScreenshot(`${name}-${theme}.png`)
      const { violations } = await new AxeBuilder({ page }).analyze()
      expect(violations.map((violation) => `${name}: ${violation.id}`)).toEqual([])
      expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0)
      const small = await page.locator('a, button, input').evaluateAll((targets) =>
        targets.filter((target) => target.checkVisibility() && (target.clientHeight < 48 || target.clientWidth < 48)).map((target) => target.outerHTML),
      )
      expect(small).toEqual([])
    }
  })
}

test('no label is cut on a narrow phone, in any language', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 })
  for (const language of ['en', 'fr', 'nl', 'de', 'es']) {
    await page.goto('/')
    await page.evaluate((name) => localStorage.setItem('qorvel.language', name), language)
    for (const address of Object.values(screens)) {
      await page.goto('about:blank')
      await page.goto(address)
      await expect(page.locator('html')).toHaveAttribute('lang', language)
      await page.evaluate(() => document.fonts.ready)
      const cut = await page.locator('h1, nav span, .tile span, .row span, .segments button, .menu button').evaluateAll((labels) =>
        labels.filter((label) => label.scrollWidth > label.clientWidth && getComputedStyle(label).display !== 'inline').map((label) => label.textContent),
      )
      expect(cut, `${language} ${address}`).toEqual([])
    }
  }
})
