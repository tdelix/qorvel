import { expect, type Page } from '@playwright/test'
import { pbkdf2Sync } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectReached, expectToFit, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

// The settings of one device, brought to another: all that changes is shown first, and nothing else is written.

const act = actOn<Actions>()
type Said = Record<string, string | number>
const { card } = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/device-settings-v1.json'), 'utf8')) as { card: Record<string, object> }
const cardOf = (model: string, settings: object = card) => ({ 'about/model': model, 'about/app_version': '0.0.22', 'about/settings': JSON.stringify(settings) })
const { idle_stop_hours, render_setting, update_channel } = card
const phone = cardOf('Fictive Phone', { idle_stop_hours, render_setting, update_channel })
const remote = JSON.stringify({ format: 1, overrides: [{ context: 'live', key: 184, gesture: 'SHORT', action: 'GUIDE' }], global: [] })
const chosen = {
  ...cardOf('Fictive TV 4K'),
  'set/idle_stop_hours': 2,
  'set/screen_margin': 3,
  'set/render_setting': 'light',
  'set/remote_mapping': remote,
  'own/layout/viewer/ranking': 'theme',
}

const main = (page: Page) => page.getByRole('main')
const sheet = (page: Page) => page.getByRole('dialog')
const box = (page: Page, name: string | RegExp) => main(page).getByRole('checkbox', { name })
const see = (page: Page) => main(page).getByRole('button', { name: /^Voir/ })
const copy = (page: Page) => sheet(page).getByRole('button', { name: 'Copier', exact: true })
const setOn = async (page: Page, device: 'tv' | 'box') => Object.fromEntries(Object.entries(await act(page, 'deviceRecord', device)).filter(([field, value]) => /^(set|own)\//.test(field) && value !== null))
const visit = async (page: Page) => {
  const its = page.url()
  await page.goto('about:blank')
  await openPage(page, its)
  await expect(main(page).getByRole('heading', { name: 'Vers' }).or(main(page).locator('#copy-where'))).toBeVisible()
}
const withCopy = (page: Page, tv: Said, other: Said, use: (address: string) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.manage)
    await act(page, 'join', { wrote: { tv: 1, box: 1 }, said: { tv, box: other } })
    await main(page).getByRole('link', { name: 'Appareils' }).click()
    await main(page).getByRole('link', { name: 'TV du salon' }).click()
    await main(page).getByRole('link', { name: 'Copier vers…' }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Copier les réglages')
    await use(address)
  })

test('all that changes is shown, then copied, answered for and taken back', async ({ page }) => {
  await withCopy(page, chosen, { ...cardOf('Fictive TV 4K'), 'set/screen_margin': 1 }, async () => {
    await expect(main(page).getByRole('button', { name: 'Choisissez un appareil' })).toBeDisabled()
    await box(page, /^Ancienne box/).check()
    await expect(main(page)).toContainText('Fictive TV 4K · même modèle')
    await expect(box(page, /^Rendu/)).toBeChecked()
    await expect(box(page, /^Lecture/)).toHaveAccessibleName('Lecture 1 changement')
    await expect(box(page, /^Application/)).toHaveAccessibleName('Application Déjà identique')
    await see(page).click()
    await expect(sheet(page)).toHaveAccessibleName('Ce qui change')
    await expect(sheet(page).locator('.changes li')).toHaveText([
      /Arrêt automatique.*Comme à l’origine.*2 heures/,
      /Classer les chaînes.*Pays \(Suit le profil\).*Thème \(Propre à cet appareil\)/,
      /Effets visuels.*Automatique.*Léger/,
      /Marges d’écran.*1.%.*3.%/,
      /Vert · Direct · Appui court.*Guide/,
    ])
    expect(await setOn(page, 'box'), 'nothing is written before it is agreed to').toEqual({ 'set/screen_margin': 1 })
    await copy(page).click()
    await expect(main(page)).toContainText('Réglages de TV du salon copiés.')
    const { 'set/remote_mapping': its, ...others } = await setOn(page, 'box')
    expect(JSON.parse(`${its}`)).toEqual(JSON.parse(remote))
    expect(others).toEqual({ 'set/idle_stop_hours': 2, 'set/screen_margin': 3, 'set/render_setting': 'light', 'own/layout/viewer/ranking': 'theme' })
    const result = main(page).getByRole('link', { name: /^Ancienne box/ })
    await expect(result).toContainText('5 changements · 5 en attente')
    await act(page, 'answer', 'box', 'set/idle_stop_hours', 'applied')
    await act(page, 'answer', 'box', 'set/screen_margin', 'refused', 1)
    // The next exchange has it drawn.
    await act(page, 'openWhole')
    await expect(result).toContainText('5 changements · 3 en attente · 1 refusé par l’appareil')
  })
})

test('a copy is taken back as a whole', async ({ page }) => {
  await withCopy(page, chosen, { ...cardOf('Fictive TV 4K'), 'set/screen_margin': 1 }, async () => {
    await box(page, /^Ancienne box/).check()
    await see(page).click()
    await copy(page).click()
    await main(page).getByRole('button', { name: 'Annuler', exact: true }).click()
    await expect(main(page)).toContainText('Annulé')
    expect(await setOn(page, 'box')).toEqual({ 'set/screen_margin': 1 })
    await expect(see(page)).toHaveText('Voir les 5 changements')
  })
})

test('another model is given no key and no picture unless it is asked for, and never what it cannot do', async ({ page }) => {
  await withCopy(page, chosen, phone, async () => {
    await expect(box(page, /^Rendu/)).toBeChecked()
    await box(page, /^Ancienne box/).check()
    await expect(box(page, /^Rendu/)).toHaveAccessibleName('Rendu Décochée : modèle différent')
    await expect(box(page, /^Rendu/)).not.toBeChecked()
    await expect(box(page, /^Boutons/)).not.toBeChecked()
    await expect(see(page)).toHaveText('Voir les 2 changements')
    await box(page, /^Rendu/).check()
    await box(page, /^Boutons/).check()
    await expect(box(page, /^Rendu/)).toHaveAccessibleName('Rendu Modèle différent : à vérifier ensuite sur l’appareil')
    await see(page).click()
    await expect(sheet(page)).toContainText('Pas copié, car cet appareil ne l’a pas : Marges d’écran, Boutons de la télécommande.')
    await copy(page).click()
    await expect(main(page)).toContainText('copiés. Chaque')
    expect(await setOn(page, 'box')).toEqual({ 'set/idle_stop_hours': 2, 'set/render_setting': 'light', 'own/layout/viewer/ranking': 'theme' })
  })
})

test('the test versions are offered apart, and brought only when they are ticked', async ({ page }) => {
  await withCopy(page, { ...cardOf('Fictive TV 4K'), 'set/update_channel': 'test' }, cardOf('Fictive TV 4K'), async () => {
    await box(page, /^Ancienne box/).check()
    const previews = box(page, /^Versions de test/)
    await expect(previews).toHaveAccessibleName('Versions de test 1 changement')
    await expect(previews).not.toBeChecked()
    await expect(box(page, /^Application/)).toBeChecked()
    await expect(main(page).getByRole('button', { name: 'Rien à changer' })).toBeDisabled()
    await previews.check()
    await see(page).click()
    await expect(sheet(page).locator('.changes li')).toHaveText([/Versions de test.*Comme à l’origine.*Activé/])
    await copy(page).click()
    await expect(main(page)).toContainText('copiés. Chaque')
    expect(await setOn(page, 'box')).toEqual({ 'set/update_channel': 'test' })
  })
})

test('a remote that no longer opens the list is told to be so before it is copied', async ({ page }) => {
  const overrides = [21, 22, 4].map((key) => ({ context: 'live', key, gesture: 'SHORT', action: 'NONE' }))
  await withCopy(page, { ...cardOf('Fictive TV 4K'), 'set/remote_mapping': JSON.stringify({ format: 1, overrides, global: [] }) }, cardOf('Fictive TV 4K'), async () => {
    await box(page, /^Ancienne box/).check()
    await see(page).click()
    await expect(sheet(page)).toContainText('ni les flèches, ni OK, ni Retour n’ouvrent la liste')
    await expectAccessible(page, 'the warning')
    await copy(page).click()
    await expect(main(page)).toContainText('copiés. Chaque')
  })
})

for (const [whose, device] of [['the device that it goes to', 'box'], ['the one that it comes from', 'tv']] as const) {
  test(`nothing is copied when ${whose} changed since the list was shown`, async ({ page }) => {
    await withCopy(page, chosen, cardOf('Fictive TV 4K'), async () => {
      await box(page, /^Ancienne box/).check()
      await see(page).click()
      await expect(copy(page)).toBeVisible()
      await act(page, 'write', [{ record: await act(page, 'recordOf', device), field: 'set/idle_stop_hours', value: 4 }])
      const before = await setOn(page, 'box')
      await copy(page).click()
      await expect(main(page)).toContainText('Rien n’a été copié : un réglage a changé entre-temps.')
      expect(await setOn(page, 'box')).toEqual(before)
    })
  })
}

test('devices that nothing can be set on are named, and not offered', async ({ page }) => {
  await withCopy(page, chosen, {}, async () => {
    await expect(main(page)).toContainText('Aucun autre appareil ne peut recevoir de réglages.')
    await expect(main(page)).toContainText(/Pas proposés.*Ancienne box/)
    await expect(main(page).getByRole('checkbox')).toHaveCount(0)
  })
})

test('in a household with a child, the PIN is asked for before anything is copied', async ({ page }) => {
  await withCopy(page, chosen, cardOf('Fictive TV 4K'), async () => {
    const salt = '5'.repeat(32)
    const child = { name: 'Petit', is_child: 1, created_at: 2, pin_hash: pbkdf2Sync('2468', Buffer.from(salt, 'hex'), 10_000, 32, 'sha256').toString('hex'), pin_salt: salt }
    await act(page, 'write', Object.entries(child).map(([field, value]) => ({ record: 'profile/child', field, value })))
    await page.evaluate(() => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', 'viewer')))
    await visit(page)
    await box(page, /^Ancienne box/).check()
    await see(page).click()
    await copy(page).click()
    await expect(sheet(page)).toContainText('PIN')
    await page.keyboard.press('Escape')
    expect(await setOn(page, 'box')).toEqual({})
    await page.evaluate(() => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', 'child')))
    await visit(page)
    await expect(box(page, /^Ancienne box/)).toBeDisabled()
    await expect(main(page).getByRole('button', { name: 'Choisissez un appareil' })).toBeDisabled()
  })
})

test('the copy is gone through with the keyboard, and fits every phone in the five languages', async ({ page }) => {
  await withCopy(page, chosen, phone, async () => {
    for (const language of languages) {
      await choose(page, 'language', language)
      await visit(page)
      if (language === 'fr') await expectReached(page, 'the copy')
      await main(page).getByRole('checkbox').first().check()
      await main(page).locator('.ticks').nth(1).getByRole('checkbox').nth(3).check()
      await expectToFit(page, `the copy, ${language}`)
      await main(page).locator('.primary').click()
      await expectToFit(page, `what changes, ${language}`)
      await page.keyboard.press('Escape')
    }
  })
})

for (const theme of ['dark', 'light'] as const) {
  for (const [size, viewport] of [['phone', { width: 360, height: 740 }], ['computer', { width: 1280, height: 800 }]] as const) {
    test(`the copy looks as validated, ${theme}, ${size}`, async ({ page }) => {
      await page.setViewportSize(viewport)
      await withCopy(page, chosen, { ...phone, 'set/render_setting': 'rich' }, async () => {
        await choose(page, 'theme', theme)
        await visit(page)
        await page.evaluate(() => document.fonts.ready)
        await box(page, /^Ancienne box/).check()
        await expect(page).toHaveScreenshot(`copy-${theme}-${size}.png`, { fullPage: true })
        await expectAccessible(page, `the copy, ${theme}`)
        await box(page, /^Rendu/).check()
        await see(page).click()
        await expect(page).toHaveScreenshot(`copy-changes-${theme}-${size}.png`)
        await expectAccessible(page, `what changes, ${theme}`)
        await copy(page).click()
        await expect(main(page)).toContainText('copiés. Chaque')
        await expect(page).toHaveScreenshot(`copy-done-${theme}-${size}.png`)
        await expectAccessible(page, `what was copied, ${theme}`)
      })
    })
  }
}
