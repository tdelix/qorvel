import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux'] }
const main = (page: Page) => page.getByRole('main')
const told = (page: Page) => page.locator('.told')
const line = (page: Page, title: string) => main(page).locator('button.row').filter({ has: page.locator('b').getByText(title, { exact: true }) })
const kept = (page: Page, record: 'profile/viewer' | 'layout/viewer') => act(page, 'fieldsOf', record)

const withVault = (page: Page, use: (address: string) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.list)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [house] })
    await openSettings(page, address)
    await use(address)
  })
/** As a first visit would: what was written since is read. */
const openSettings = async (page: Page, address: string) => {
  await page.goto('about:blank')
  await openPage(page, address + screens.profileSettings)
  await expect(main(page).getByRole('heading', { level: 2 })).toHaveCount(3)
}
const chooseIn = async (page: Page, title: string, choice: string) => {
  await line(page, title).click()
  await page.getByRole('dialog').getByRole('button', { name: choice }).click()
}

test('a colour and a language are chosen for the TV, and taken back', async ({ page }) => {
  await withVault(page, async () => {
    await expect(main(page)).toContainText('Un appareil qui a sa propre valeur la garde.')
    await expect(page.getByRole('button', { name: 'Couleur d’accent 1 sur 11' })).toHaveAttribute('aria-pressed', 'true')
    await page.getByRole('button', { name: 'Couleur d’accent 6 sur 11' }).click()
    await expect(told(page)).toContainText('Couleur d’accent 6 sur 11')
    await expect(page.getByRole('button', { name: 'Couleur d’accent 6 sur 11' })).toHaveAttribute('aria-pressed', 'true')
    expect(await kept(page, 'profile/viewer')).toMatchObject({ accent: '#5b7cfa', name: 'Viewer' })
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Annulé')
    await expect(page.getByRole('button', { name: 'Couleur d’accent 1 sur 11' })).toHaveAttribute('aria-pressed', 'true')
    expect(await kept(page, 'profile/viewer')).toMatchObject({ accent: null })

    await expect(line(page, 'Langue de l’app')).toContainText('Comme l’appareil')
    await chooseIn(page, 'Langue de l’app', 'Nederlands')
    await expect(told(page)).toContainText('Langue de l’app : Nederlands')
    expect(await kept(page, 'profile/viewer')).toMatchObject({ ui_language: 'nl' })
    // The page is still in the language of this browser.
    await expect(page.locator('html')).toHaveAttribute('lang', 'fr')
    // Back where it was opened from, for the keyboard to go on.
    await expect(line(page, 'Langue de l’app')).toBeFocused()
  })
})

test('each setting is written where the app keeps it', async ({ page }) => {
  await withVault(page, async (address) => {
    await chooseIn(page, 'Langue audio', 'Italien')
    await expect(told(page)).toContainText('Langue audio : Italien')
    await chooseIn(page, 'Sous-titres', 'Désactivés')
    await expect(told(page)).toContainText('Sous-titres : Désactivés')
    await page.getByRole('button', { name: 'Encre' }).click()
    await expect(told(page)).toContainText('Fond : Encre')
    await page.getByRole('slider', { name: 'Teinte libre' }).focus()
    await page.keyboard.press('ArrowRight')
    await expect(told(page)).toContainText('Teinte libre : 55°')
    const profile = await kept(page, 'profile/viewer')
    expect(profile).toMatchObject({ audio_languages: 'it', subtitle_languages: '', background: 'ink' })
    expect(profile['accent']).toMatch(/^#[0-9a-f]{6}$/)

    await chooseIn(page, 'Classer les chaînes', 'Pays + thème')
    await expect(told(page)).toContainText('Classer les chaînes : Pays + thème')
    await chooseIn(page, 'Groupes', 'Global')
    await expect(told(page)).toContainText('Groupes : Global')
    for (const [name, field, value] of [
      ['Regrouper les qualités', 'group_variants', 0],
      ['Noms raccourcis', 'simple_names', 0],
      ['Numéros des chaînes', 'show_numbers', 1],
    ] as const) {
      await page.getByRole('switch', { name }).click()
      await expect(page.getByRole('switch', { name })).toHaveAttribute('aria-checked', `${value === 1}`)
      await expect(told(page)).toContainText(`${name} : ${value ? 'Activé' : 'Désactivé'}`)
      expect(await kept(page, 'layout/viewer')).toMatchObject({ [field]: value })
    }
    expect(await kept(page, 'layout/viewer')).toEqual({ ranking: 'country_theme', group_mode: 'global', group_variants: 0, simple_names: 0, show_numbers: 1 })

    // Found again as they were left.
    await openSettings(page, address)
    await expect(line(page, 'Langue audio')).toContainText('Italien')
    await expect(line(page, 'Sous-titres')).toContainText('Désactivés')
    await expect(line(page, 'Classer les chaînes')).toContainText('Pays + thème')
    await expect(page.getByRole('slider', { name: 'Teinte libre' })).toHaveValue('55')
    await expect(page.getByRole('button', { name: 'Encre' })).toHaveAttribute('aria-pressed', 'true')

    // Both colours at once, taken back at once.
    await page.getByRole('button', { name: 'Revenir aux couleurs d’origine' }).click()
    await expect(told(page)).toContainText('Couleurs d’origine')
    expect(await kept(page, 'profile/viewer')).toMatchObject({ accent: null, background: null })
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Annulé')
    expect(await kept(page, 'profile/viewer')).toMatchObject({ accent: profile['accent'], background: 'ink' })
  })
})

test('what another device chose meanwhile is not taken back, nor is the same value written again', async ({ page }) => {
  await withVault(page, async () => {
    await page.getByRole('button', { name: 'Ardoise' }).click()
    await expect(told(page)).toContainText('Fond : Ardoise')
    const waiting = await act(page, 'waiting')
    await page.getByRole('button', { name: 'Ardoise' }).click()
    await act(page, 'write', [{ record: 'profile/viewer', field: 'background', value: 'black' }])
    expect(await act(page, 'waiting')).toBe(waiting + 1)
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toContainText('Rien n’a été annulé')
    expect(await kept(page, 'profile/viewer')).toMatchObject({ background: 'black' })
  })
})

test('what a later version chose is shown as the TV shows it', async ({ page }) => {
  await withVault(page, async (address) => {
    const said = (record: string, fields: object) => Object.entries(fields).map(([field, value]) => ({ record, field, value }))
    await act(page, 'write', [
      ...said('profile/viewer', { accent: 'marble', background: 'marble', ui_language: 'pt', audio_languages: 'ga,fr', subtitle_languages: 'fr-BE' }),
      ...said('layout/viewer', { ranking: 'later', group_mode: 'later' }),
    ])
    await openSettings(page, address)
    await expect(page.getByRole('button', { name: 'Couleur d’accent 1 sur 11' })).toHaveAttribute('aria-pressed', 'true')
    await expect(page.getByRole('button', { name: 'Nuit' })).toHaveAttribute('aria-pressed', 'true')
    await expect(line(page, 'Langue audio')).toContainText('Irlandais')
    await expect(line(page, 'Sous-titres')).toContainText('Français')
    await expect(line(page, 'Classer les chaînes')).toContainText('Pays')
    await expect(line(page, 'Groupes')).toContainText('Par pays')
  })
})

test('the settings of a profile are used with the keyboard, in the five languages, and fit', async ({ page }) => {
  await withVault(page, async (address) => {
    await expectAccessible(page, 'the settings')
    await line(page, 'Classer les chaînes').focus()
    await page.keyboard.press('Enter')
    await expectAccessible(page, 'a choice')
    await page.keyboard.press('Escape')
    await expect(line(page, 'Classer les chaînes')).toBeFocused()
    const actions = await main(page).locator('button, input').count()
    await page.getByRole('heading', { level: 1 }).focus()
    for (let presses = 0; presses < actions; presses++) {
      await page.keyboard.press('Tab')
      expect(await focused(page)).toMatchObject({ isSeen: true })
    }
    await expect(main(page).locator('button, input').last()).toBeFocused()
    for (const language of languages) {
      await choose(page, 'language', language)
      await openSettings(page, address)
      await expectToFit(page, `the settings, ${language}`)
      await main(page).locator('button.row').first().click()
      await expectToFit(page, `a choice, ${language}`)
    }
  })
})

test('two profiles keep their own, and the site of no vault says so', async ({ page }) => {
  await withVault(page, async (address) => {
    const other = { name: 'Autre', is_child: 1, created_at: 2 }
    await act(page, 'write', Object.entries(other).map(([field, value]) => ({ record: 'profile/other', field, value })))
    await page.goto('about:blank')
    await openPage(page, address + screens.profileSettings)
    await page.getByRole('button', { name: 'Autre' }).click()
    await expect(page.getByRole('banner')).toContainText('Autre')
    // As on the TV, which asks for no PIN here.
    await page.getByRole('button', { name: 'Noir' }).click()
    await expect(told(page)).toContainText('Fond : Noir')
    expect(await act(page, 'fieldsOf', 'profile/other')).toMatchObject({ background: 'black' })
    expect(await kept(page, 'profile/viewer')).not.toHaveProperty('background')
  })
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.profileSettings)
    await expect(main(page)).toContainText('Ce site n’est pas encore relié à votre TV')
  })
})

for (const theme of ['dark', 'light'] as const) {
  test(`the settings of a profile look as validated, ${theme}`, async ({ page }) => {
    await withVault(page, async (address) => {
      await choose(page, 'theme', theme)
      await act(page, 'write', [{ record: 'profile/viewer', field: 'accent', value: '#3fa7e0' }, { record: 'profile/viewer', field: 'background', value: 'ink' }])
      await openSettings(page, address)
      await page.evaluate(() => document.fonts.ready)
      await expect(page).toHaveScreenshot(`vault-profile-settings-${theme}.png`)
      await expectAccessible(page, theme)
      await line(page, 'Sous-titres').click()
      await expect(page).toHaveScreenshot(`vault-profile-choice-${theme}.png`)
    })
  })
}
