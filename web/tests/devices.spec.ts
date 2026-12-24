import { expect, type Page } from '@playwright/test'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectReached, expectToFit, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const { card } = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/device-settings-v1.json'), 'utf8')) as { card: object }
const about = { 'about/model': 'Fictive TV 4K', 'about/app_version': '0.0.22', 'about/render_level': 'rich', 'about/settings': JSON.stringify(card) }

const main = (page: Page) => page.getByRole('main')
const sheet = (page: Page) => page.getByRole('dialog')
const told = (page: Page) => page.locator('.told')
const setting = (page: Page, title: string) => page.locator('.setting').filter({ hasText: title })
const line = (page: Page, title: string) => setting(page, title).locator('button.row')
const pick = async (page: Page, title: string, name: string) => {
  await line(page, title).click()
  await sheet(page).getByRole('button', { name, exact: true }).click()
}
const keep = (page: Page, title: string) => page.getByRole('button', { name: `Garder ici · ${title}`, exact: true })
const follow = (page: Page, title: string) => page.getByRole('button', { name: `Suivre le profil · ${title}`, exact: true })
const undo = (page: Page) => told(page).getByRole('button', { name: 'Annuler' }).click()
const held = async (page: Page, field: string) => (await act(page, 'deviceRecord', 'tv'))[field]

const withVault = (page: Page, use: (address: string) => Promise<void>, said: Parameters<Actions['join']>[0]['said'] = { tv: about }) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.manage)
    await act(page, 'join', { wrote: { tv: 1, box: 1 }, said })
    await use(address)
  })
/** As a first visit would: what was written since is read. */
const openDevice = async (page: Page, address: string, name = 'TV du salon') => {
  await page.goto('about:blank')
  await openPage(page, address + screens.manage)
  await main(page).getByRole('link', { name: 'Appareils' }).click()
  await main(page).getByRole('link', { name }).click()
  await expect(page.getByRole('heading', { level: 2, name })).toBeVisible()
}

test('a setting is chosen for a device, which answers when it is on, and taken back', async ({ page }) => {
  await withVault(page, async (address) => {
    await openDevice(page, address)
    await expect(line(page, 'Niveau de rendu')).toContainText('Automatique (Riche)')
    await expect(line(page, 'Écran au démarrage')).toContainText('Comme à l’origine')
    await expect(main(page)).toContainText('0.0.22')

    await pick(page, 'Marges d’écran', '3 %')
    await expect(told(page)).toContainText('En attente de « TV du salon »')
    await expect(setting(page, 'Marges d’écran')).toContainText('En attente de l’appareil')
    await expect(main(page)).toContainText('1 réglage en attente')
    expect(await held(page, 'set/screen_margin')).toBe(3)
    await undo(page)
    await expect(told(page)).toHaveText('Annulé')
    await expect(line(page, 'Marges d’écran')).toContainText('Comme à l’origine')

    await pick(page, 'Marges d’écran', '2 %')
    await expect(told(page)).toContainText('2 %')
    await act(page, 'answer', 'tv', 'set/screen_margin', 'applied')
    await pick(page, 'Écran au démarrage', 'Guide')
    await expect(told(page)).toContainText('Guide')
    await expect(setting(page, 'Marges d’écran')).toContainText('Appliqué')
    await act(page, 'answer', 'tv', 'set/start_screen', 'refused', 'list')
    await undo(page)
    await expect(told(page)).toHaveText('Rien n’a été annulé : ce réglage a changé entre-temps.')
    await expect(setting(page, 'Écran au démarrage')).toContainText('Liste des chaînes')
    await expect(setting(page, 'Écran au démarrage')).toContainText('Refusé par l’appareil')
  })
})

test('a setting of the profile is kept on the device, changed there alone, then follows again', async ({ page }) => {
  await withVault(page, async (address) => {
    await openDevice(page, address)
    await expect(setting(page, 'Classer les chaînes')).toContainText('Suit le profil')
    await pick(page, 'Classer les chaînes', 'Thème')
    await expect(told(page)).toContainText('Thème')
    await expect(told(page)).not.toContainText('En attente')
    expect(await held(page, 'own/layout/viewer/ranking')).toBeUndefined()

    await keep(page, 'Classer les chaînes').click()
    await expect(setting(page, 'Classer les chaînes')).toContainText('Propre à cet appareil')
    await expect(line(page, 'Classer les chaînes'), 'its value stays').toContainText('Thème')
    expect(await held(page, 'own/layout/viewer/ranking')).toBe('theme')
    await pick(page, 'Classer les chaînes', 'Pays')
    await expect(told(page)).toContainText('En attente de « TV du salon »')
    expect(await held(page, 'own/layout/viewer/ranking')).toBe('country')

    await follow(page, 'Classer les chaînes').click()
    await expect(line(page, 'Classer les chaînes'), 'that of the others').toContainText('Thème')
    await undo(page)
    await expect(line(page, 'Classer les chaînes')).toContainText('Pays')
    await expect(setting(page, 'Classer les chaînes')).toContainText('Propre à cet appareil')
  })
})

test('the devices are told apart: one to set, one of an old app, and one that keeps a value for itself', async ({ page }) => {
  await withVault(page, async (address) => {
    await openPage(page, address + screens.devices)
    await expect(main(page).getByRole('link')).toHaveText([/TV du salon\s*Fictive TV 4K/, /Ancienne box/])
    await openDevice(page, address, 'Ancienne box')
    await expect(main(page).getByRole('button')).toHaveCount(0)
  })
})

test('another television that keeps a value of its own is named beside the shared one', async ({ page }) => {
  await withVault(
    page,
    async (address) => {
      await openDevice(page, address)
      await expect(setting(page, 'Numéros des chaînes')).toContainText('Autre valeur sur : Ancienne box')
      await expect(setting(page, 'Regrouper les qualités')).not.toContainText('Autre valeur')
    },
    { tv: about, box: { ...about, 'own/layout/viewer/show_numbers': 1 } },
  )
})

test('what this site does not know is said, and neither shown nor erased', async ({ page }) => {
  const settings = JSON.stringify({ ...card, of_later: { among: ['a'] }, screen_margin: { from: 0, to: 9_000_000_000 } })
  await withVault(
    page,
    async (address) => {
      await openDevice(page, address)
      await expect(setting(page, 'Écran au démarrage')).toContainText('Valeur d’une autre version de QorveL')
      await expect(main(page)).not.toContainText('a long story')
      await expect(main(page)).not.toContainText('of_later')
      await line(page, 'Marges d’écran').click()
      await expect(sheet(page).locator('.menu button')).toHaveCount(21)
      expect(await held(page, 'set/of_later')).toBe('b')
    },
    { tv: { ...about, 'about/settings': settings, 'set/start_screen': 'a long story', 'set/of_later': 'b' } },
  )
})

test('the profile of a child reads the settings and changes none', async ({ page }) => {
  await withVault(page, async (address) => {
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await openDevice(page, address)
    await expect(main(page)).toContainText('Ceci est un profil enfant')
    await expect(line(page, 'Marges d’écran')).toBeDisabled()
    await expect(keep(page, 'Classer les chaînes')).toBeDisabled()
    await expectAccessible(page, 'a child')
  })
})

test('an adult sets a device for another profile', async ({ page }) => {
  await withVault(page, async (address) => {
    await act(page, 'write', [{ record: 'profile/other', field: 'name', value: 'Fictive Two' }, { record: 'profile/other', field: 'created_at', value: 2 }])
    await page.goto('about:blank')
    await openPage(page, address + screens.devices)
    await main(page).getByRole('link', { name: 'TV du salon' }).click()
    await main(page).getByRole('button', { name: 'Viewer' }).click()
    await main(page).getByRole('group', { name: 'Profil réglé' }).getByRole('button', { name: 'Fictive Two' }).click()
    await keep(page, 'Classer les chaînes').click()
    await expect(setting(page, 'Classer les chaînes')).toContainText('Propre à cet appareil')
    expect(Object.keys(await act(page, 'deviceRecord', 'tv'))).toContain('own/layout/other/ranking')
    await main(page).getByRole('group', { name: 'Profil réglé' }).getByRole('button', { name: 'Viewer' }).click()
    await expect(setting(page, 'Classer les chaînes')).toContainText('Suit le profil')
  })
})

test('a device that left the vault is said to be gone', async ({ page }) => {
  await withVault(page, async (address) => {
    await openPage(page, `${address}${screens.device}${'ab'.repeat(16)}`)
    await expect(main(page)).toContainText('ne fait plus partie de ce coffre')
    await main(page).getByRole('link', { name: 'Appareils' }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Appareils')
  })
})

test('the screens fit and are accessible in every language', async ({ page }) => {
  test.setTimeout(180_000)
  await withVault(
    page,
    async (address) => {
      for (const language of languages) {
        await choose(page, 'language', language)
        await openPage(page, address + screens.devices)
        await expect(main(page).getByRole('link').first()).toBeVisible()
        await expectToFit(page, `devices, ${language}`)
        await main(page).getByRole('link').first().click()
        await expect(main(page).locator('.setting').first()).toBeVisible()
        await expectToFit(page, `device, ${language}`)
      }
      for (const theme of ['dark', 'light']) {
        await choose(page, 'theme', theme)
        await page.reload()
        await expect(main(page).locator('.setting').first()).toBeVisible()
        await expectAccessible(page, theme)
      }
      await page.reload()
      await expect(main(page).locator('.setting').first()).toBeVisible()
      await expectReached(page, 'device')
    },
    { tv: { ...about, 'set/screen_margin': 9, 'own/layout/viewer/ranking': 'theme' }, box: { ...about, 'own/layout/viewer/show_numbers': 1 } },
  )
})
