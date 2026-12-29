import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux', 'Fictive Trois'] }
const main = (page: Page) => page.getByRole('main')
const lines = (page: Page) => page.locator('.hidden li')
const said = (page: Page) => lines(page).locator('span').evaluateAll((all) => all.map((one) => [...one.children].map((part) => part.textContent)))
const told = (page: Page) => page.locator('.told')
const showAgain = (page: Page, name: string) => lines(page).getByRole('button', { name: `Réafficher ${name}` })
const channels = (page: Page) => page.locator('.channels li b')

const withVault = (page: Page, use: (address: string) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.list)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [house] })
    await act(page, 'openLists')
    await expect(channels(page)).toHaveText(house.channels)
    await use(address)
  })
const openHidden = async (page: Page, address: string) => {
  // As a first visit would: what was written since is read.
  await page.goto('about:blank')
  await openPage(page, address + screens.hidden)
}
const hide = (page: Page, items: string[]) => act(page, 'write', items.map((element) => ({ record: element.startsWith('movie_') || element.startsWith('series_') ? 'hidden_categories/viewer' : 'hidden/viewer', element, isIn: true })))

test('a country that was hidden is shown again, and hidden anew by taking that back', async ({ page }) => {
  await withVault(page, async () => {
    await page.getByRole('button', { name: 'Actions sur Belgique' }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Masquer le pays' }).click()
    await expect(channels(page)).toHaveCount(0)
    await page.getByRole('navigation').getByRole('link', { name: 'Gérer' }).click()
    await page.getByRole('link', { name: 'Éléments masqués' }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Éléments masqués')
    await expect.poll(() => said(page)).toEqual([['Belgique', 'Pays']])

    await showAgain(page, 'Belgique').click()
    await expect(told(page)).toContainText('Réaffiché : Belgique')
    await expect(lines(page)).toHaveCount(0)
    await expect(main(page)).toContainText('Rien n’est masqué.')
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Annulé')
    await expect.poll(() => said(page)).toEqual([['Belgique', 'Pays']])

    await showAgain(page, 'Belgique').click()
    await expect(lines(page)).toHaveCount(0)
    await page.getByRole('navigation').getByRole('link', { name: 'Liste' }).click()
    await expect(channels(page)).toHaveText(house.channels)
  })
})

test('everything is listed as on the TV, without what is adult nor any identifier', async ({ page }) => {
  await withVault(page, async (address) => {
    const names = { 'channel_meta/s0/late': 'XXX Fictive', 'channel_meta/s0/lost': 'Fictive Perdue', 'movie_category_meta/s0/drama': 'Drames', 'movie_category_meta/s0/late': 'Adultes' }
    await act(page, 'write', Object.entries(names).map(([record, value]) => ({ record, field: 'delivered_name', value })))
    await hide(page, ['series_category/s0/7', 'movie_category/s0/drama', 'movie_category/s0/late', 'theme/sport', 'country/', 'country_theme/BE/news', 'group/s0/g', 'group/away/9', 'channel/s0/late', 'channel/s0/lost', 'channel/away/8', 'channel/s0/1'])
    await openHidden(page, address)
    await expect(lines(page).first()).toBeVisible()
    await expect.poll(() => said(page)).toEqual([
      ['Chaîne sans nom', 'Chaîne · Plus chez son fournisseur'],
      ['Chaîne sans nom', 'Chaîne'],
      ['Fictive Deux', 'Chaîne'],
      ['Belgique · Infos', 'Groupe'],
      ['Groupe', 'Groupe'],
      ['Nom inconnu', 'Groupe'],
      ['Pays inconnu', 'Pays'],
      ['Sport', 'Thème'],
      ['Drames', 'Films'],
      ['Nom inconnu', 'Séries'],
    ])
    await expectAccessible(page, 'the hidden items')

    // With the keyboard: what is shown again leaves its place to the next one.
    await showAgain(page, 'Fictive Deux').focus()
    await page.keyboard.press('Enter')
    await expect(lines(page)).toHaveCount(9)
    expect(await focused(page)).toMatchObject({ isSeen: true })
    await expect(showAgain(page, 'Belgique · Infos')).toBeFocused()
    await showAgain(page, 'Drames').click()
    await expect(told(page)).toContainText('Réaffiché : Drames')
    await expect(lines(page)).toHaveCount(8)

    for (const language of languages) {
      await choose(page, 'language', language)
      await openHidden(page, address)
      await expect(lines(page)).toHaveCount(8)
      await expectToFit(page, `the hidden items, ${language}`)
    }
    await page.getByRole('heading', { level: 1 }).focus()
    await expectReachedInMain(page)
  })
})

test('the keyboard keeps its place when the list is read again before it has the gesture', async ({ page }) => {
  await withVault(page, async (address) => {
    await hide(page, ['channel/s0/0', 'channel/s0/1', 'channel/s0/2'])
    await openHidden(page, address)
    await expect(lines(page)).toHaveCount(3)
    await act(page, 'slowSealing', 1_500)
    await showAgain(page, 'Fictive Deux').focus()
    await page.keyboard.press('Enter')
    await act(page, 'openLists')
    await expect(lines(page)).toHaveCount(2)
    await expect(told(page)).toContainText('Réaffiché : Fictive Deux')
    await expect(main(page).locator('.hidden button:focus')).toHaveCount(1)
  })
})

/** From the title of the screen on: what is before it is of every screen. */
async function expectReachedInMain(page: Page): Promise<void> {
  const buttons = await main(page).getByRole('button').count()
  for (let presses = 0; presses < buttons; presses++) {
    await page.keyboard.press('Tab')
    expect(await focused(page)).toMatchObject({ isSeen: true })
  }
  await expect(main(page).getByRole('button').last()).toBeFocused()
}

test('the menus of the list lead there, and the arrow back to the list', async ({ page }) => {
  await withVault(page, async () => {
    await page.getByRole('button', { name: 'Actions sur Fictive Une' }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Masquer…' }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Masquer Fictive Une' }).click()
    await expect(channels(page)).toHaveText(['Fictive Deux', 'Fictive Trois'])
    await page.getByRole('button', { name: 'Actions sur Fictive Deux' }).click()
    await page.getByRole('dialog').getByRole('link', { name: 'Éléments masqués…' }).click()
    await expect.poll(() => said(page)).toEqual([['Fictive Une', 'Chaîne']])
    await showAgain(page, 'Fictive Une').click()
    await expect(lines(page)).toHaveCount(0)
    await page.getByRole('link', { name: 'Retour' }).click()
    await expect(channels(page)).toHaveText(house.channels)
    expect(new URL(page.url()).hash).toBe('#/list')
  })
})

for (const theme of ['dark', 'light'] as const) {
  test(`the hidden items look as validated, ${theme}`, async ({ page }) => {
    await withVault(page, async (address) => {
      await choose(page, 'theme', theme)
      await hide(page, ['theme/sport', 'country/BE', 'group/s0/g', 'channel/s0/gone', 'channel/s0/1'])
      await openHidden(page, address)
      await expect(lines(page)).toHaveCount(5)
      await showAgain(page, 'Sport').click()
      await expect(told(page)).toContainText('Réaffiché : Sport')
      await page.evaluate(() => document.fonts.ready)
      await expect(page).toHaveScreenshot(`vault-hidden-${theme}.png`)
      await expectAccessible(page, theme)
    })
  })
}

test('a child sees what is hidden from it, and does not show it again', async ({ page }) => {
  await withVault(page, async (address) => {
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await hide(page, ['channel/s0/0', 'movie_category/s0/drama'])
    await openHidden(page, address)
    await expect.poll(() => said(page)).toEqual([['Fictive Une', 'Chaîne']])
    await expect(main(page)).toContainText('elle demande le code PIN')
    await expect(main(page).getByRole('button')).toHaveCount(0)
  })
})

test('nothing is hidden, or the site is of no vault: it says so', async ({ page }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openHidden(page, address)
    await expect(main(page)).toContainText('Ce site n’est pas encore relié à votre TV')
    await act(page, 'join', { wrote: { tv: 1 }, sources: [house] })
    await openHidden(page, address)
    await expect(main(page)).toHaveText('Rien n’est masqué.')
    await expectAccessible(page, 'nothing hidden')
  })
})
