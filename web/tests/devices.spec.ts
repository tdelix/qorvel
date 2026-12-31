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
type Household = Parameters<Actions['join']>[0]
const { card } = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/device-settings-v1.json'), 'utf8')) as { card: object }
const about = { 'about/model': 'Fictive TV 4K', 'about/app_version': '0.0.22', 'about/render_level': 'rich', 'about/settings': JSON.stringify(card) }

const main = (page: Page) => page.getByRole('main')
const row = (page: Page, name: string) => main(page).locator('.row.device').filter({ has: page.locator('b').getByText(name, { exact: true }) })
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

const withVault = (page: Page, use: (address: string) => Promise<void>, said: Household['said'] = { tv: about }, household: Household = {}) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.manage)
    await act(page, 'join', { wrote: { tv: 1, box: 1 }, said, ...household })
    await use(address)
  })
/** As a first visit would: what was written since is read. */
const openDevice = async (page: Page, address: string, name = 'TV du salon') => {
  await page.goto('about:blank')
  await openPage(page, address + screens.manage)
  await main(page).getByRole('link', { name: 'Appareils' }).click()
  await row(page, name).click()
  await expect(page.getByRole('heading', { level: 2, name })).toBeVisible()
}

test('a setting is chosen for a device, which answers when it is on, and taken back', async ({ page }) => {
  await withVault(page, async (address) => {
    await openDevice(page, address)
    await expect(line(page, 'Effets visuels')).toContainText('Automatique (Riche)')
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
    await expect(main(page).getByRole('button')).toHaveText(['Retirer du coffre'])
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

const askOut = (page: Page, name: string) => main(page).getByRole('button', { name: `Retirer du coffre · ${name}` })
const goesOut = (page: Page) => sheet(page).getByRole('button', { name: 'Retirer du coffre' })
const question = (page: Page) => main(page).getByRole('region', { name: /TV du salon/ })
const leavingText = 'Retrait demandé'

test('every device says how it came, and this browser is told from the others and does not take itself out', async ({ page }) => {
  await withVault(
    page,
    async (address) => {
      await openPage(page, address + screens.devices)
      await expect(main(page).getByRole('link')).toHaveCount(4)
      await expect(row(page, 'Tablette de passage')).toContainText('Ajouté depuis « TV du salon »')
      await expect(row(page, 'Navigateur inconnu')).toContainText('Ajouté depuis « Tablette de passage »')
      const here = main(page).locator('div.row.device')
      await expect(here).toHaveCount(1)
      await expect(here).toContainText('Cet appareil')
      await expect(main(page).getByRole('button')).toHaveCount(0)
    },
    { tv: about },
    { hasGuests: true },
  )
})

test('a browser that is alone in its vault says so', async ({ page }) => {
  await withVault(page, async (address) => {
    await openPage(page, address + screens.devices)
    await expect(row(page, 'Navigateur')).toHaveCount(1)
    await expect(main(page).getByRole('link')).toHaveCount(0)
    await expect(main(page).locator('.hint')).toBeVisible()
  }, {}, { isAlone: true, wrote: {} })
})

test('a device is taken out after a question that starts on keeping it, and is said to be out', async ({ page }) => {
  await withVault(page, async (address) => {
    await openDevice(page, address, 'Ancienne box')
    await act(page, 'openWhole')
    await askOut(page, 'Ancienne box').click()
    await expect(sheet(page).getByRole('heading')).toContainText('Ancienne box')
    await expect(sheet(page)).toContainText('mots de passe')
    await expect(sheet(page).locator('.about')).toHaveText('Navigateur · Ajouté avec les 24 mots')
    await expect(sheet(page).getByRole('button', { name: 'Le garder' })).toBeFocused()
    await page.keyboard.press('Enter')
    await expect(sheet(page)).toHaveCount(0)
    expect(await act(page, 'leaving')).toEqual({ pending: [], dropped: [], out: [] })

    await askOut(page, 'Ancienne box').click()
    await goesOut(page).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Appareils')
    await expect(main(page).getByRole('status').getByText('« Ancienne box » n’a plus sa place dans le coffre.')).toBeInViewport({ ratio: 1 })
    await expect(main(page).locator('div.row.device').filter({ hasText: 'Ancienne box' })).toHaveCount(1)
    await expect(row(page, 'Ancienne box')).not.toHaveAttribute('href')
    expect(await act(page, 'leaving')).toEqual({ pending: [], dropped: ['Ancienne box'], out: ['Ancienne box'] })
  })
})

test('a removal that the storage did not hear of is shown after the page is opened again, until it is done', async ({ page }) => {
  await withVault(page, async (address) => {
    await openDevice(page, address, 'Ancienne box')
    await act(page, 'openWhole', true)
    await askOut(page, 'Ancienne box').click()
    await goesOut(page).click()
    await expect(row(page, 'Ancienne box')).toContainText(leavingText)
    await openPage(page, address + screens.devices)
    await page.reload()
    await expect(row(page, 'Ancienne box')).toContainText(leavingText)
    await row(page, 'Ancienne box').click()
    await expect(main(page).locator('.standing').last()).toContainText(leavingText)
    await expect(askOut(page, 'Ancienne box')).toHaveCount(0)
    await main(page).page().goBack()
    await act(page, 'openWhole')
    await expect(main(page).getByRole('status').getByText('« Ancienne box » n’a plus sa place dans le coffre.')).toBeVisible()
    await expect(row(page, 'Ancienne box')).not.toContainText(leavingText)
  })
})

test('those that a device had let in are asked about until the user answers, even after the page is opened again', async ({ page }) => {
  await withVault(
    page,
    async (address) => {
      await openDevice(page, address)
      await act(page, 'openWhole', true)
      await askOut(page, 'TV du salon').click()
      await goesOut(page).click()
      await expect(question(page).getByRole('listitem')).toHaveText([/Tablette de passage/, /Navigateur inconnu/])
      await openPage(page, address + screens.devices)
      await page.reload()
      await expect(question(page).getByRole('listitem')).toHaveCount(2)
      await act(page, 'openWhole')
      await expect(row(page, 'TV du salon')).not.toContainText(leavingText)
      await expect(question(page).getByRole('listitem'), 'once it is out as well').toHaveCount(2)

      await askOut(page, 'Tablette de passage').click()
      await goesOut(page).click()
      await expect.poll(() => act(page, 'leaving')).toMatchObject({ pending: [], out: ['TV du salon', 'Tablette de passage'] })
      // It came by both: it is asked about once.
      await expect(main(page).getByRole('listitem')).toHaveText([/Navigateur inconnu/])
      await main(page).getByRole('button', { name: 'Les garder' }).click()
      await expect(main(page).getByRole('listitem')).toHaveCount(0)
      await page.reload()
      await expect(row(page, 'Navigateur inconnu')).toBeVisible()
      await expect(main(page).getByRole('listitem')).toHaveCount(0)
      expect((await act(page, 'leaving')).out).not.toContain('Navigateur inconnu')
    },
    { tv: about },
    { hasGuests: true },
  )
})

test('what is said of those that are shown answers for no other', async ({ page }) => {
  await withVault(
    page,
    async (address) => {
      await openDevice(page, address)
      await act(page, 'openWhole', true)
      await askOut(page, 'TV du salon').click()
      await goesOut(page).click()
      await expect(question(page).getByRole('listitem')).toHaveCount(2)
      await main(page).getByRole('button', { name: 'Les garder' }).click()
      await expect(main(page).getByRole('listitem')).toHaveCount(0)

      // It still had its place, and let one more in before the storage heard of it.
      await act(page, 'letIn')
      await act(page, 'comeBack')
      await expect(question(page).getByRole('listitem')).toHaveText([/Tablette tardive/])
      await page.reload()
      await expect(question(page).getByRole('listitem')).toHaveText([/Tablette tardive/])

      // Another question of one that was kept is another question.
      await act(page, 'openWhole', true)
      await row(page, 'Tablette de passage').click()
      await askOut(page, 'Tablette de passage').click()
      await goesOut(page).click()
      const other = main(page).getByRole('region', { name: /Tablette de passage/ })
      await expect(other.getByRole('listitem')).toHaveText([/Navigateur inconnu/])
      await other.getByRole('button', { name: 'Les garder' }).click()
      await expect(main(page).getByRole('listitem')).toHaveText([/Tablette tardive/])
    },
    { tv: about },
    { hasGuests: true },
  )
})

test('a removal that does not go says why, and may be tried again', async ({ page }) => {
  await withVault(page, async (address) => {
    await openDevice(page, address, 'Ancienne box')
    await act(page, 'openWhole', true)
    await askOut(page, 'Ancienne box').click()
    await goesOut(page).click()
    await expect(main(page)).toContainText('Le stockage ne répond pas')
    await page.getByRole('button', { name: 'Réessayer' }).click()
    await expect(main(page)).toContainText('Le stockage ne répond pas')
    await page.goto('about:blank')
    await openPage(page, address + screens.devices)
    await expect(main(page)).toContainText('gardés, chiffrés, dans ce navigateur')
    await act(page, 'openWhole')
    await expect(main(page)).not.toContainText('gardés, chiffrés, dans ce navigateur')
    await expect(main(page)).toContainText('« Ancienne box » n’a plus sa place')
  })
})

test('a question that was just left is asked again at once, though the browser tells late that it was left', async ({ page }) => {
  await withVault(page, async (address) => {
    await openDevice(page, address, 'Ancienne box')
    await page.evaluate(() =>
      document.addEventListener(
        'close',
        (event) => {
          if (!event.isTrusted) return
          event.stopImmediatePropagation()
          setTimeout(() => event.target!.dispatchEvent(new Event('close')), 400)
        },
        { capture: true },
      ),
    )
    await askOut(page, 'Ancienne box').click()
    await page.keyboard.press('Escape')
    await askOut(page, 'Ancienne box').click()
    await page.waitForTimeout(800)
    await expect(sheet(page)).toBeVisible()
    await expect(sheet(page).getByRole('button').last()).toBeFocused()
  })
})

test('a double click asks the question, and does not answer it', async ({ page }) => {
  await withVault(page, async (address) => {
    await openDevice(page, address, 'Ancienne box')
    await act(page, 'openWhole', true)
    await askOut(page, 'Ancienne box').click()
    const answer = (await goesOut(page).boundingBox())!
    await page.keyboard.press('Escape')
    // Where the button that asks may stand on another screen.
    await askOut(page, 'Ancienne box').evaluate((button, { x, y, width, height }) => Object.assign((button as HTMLElement).style, { position: 'fixed', left: `${x}px`, top: `${y}px`, width: `${width}px`, height: `${height}px`, margin: '0' }), answer)
    await page.mouse.dblclick(answer.x + answer.width / 2, answer.y + answer.height / 2)
    await expect(sheet(page)).toBeVisible()
    expect((await act(page, 'leaving')).pending).toEqual([])
    await goesOut(page).click()
    await expect.poll(async () => (await act(page, 'leaving')).pending).toEqual(['Ancienne box'])
  })
})

test('the focus goes to the title once the line of the one that is taken out is gone', async ({ page }) => {
  await withVault(
    page,
    async (address) => {
      await openDevice(page, address)
      await act(page, 'openWhole', true)
      await askOut(page, 'TV du salon').click()
      await goesOut(page).click()
      for (const [name, left] of [['Tablette de passage', 1], ['Navigateur inconnu', 0]] as const) {
        await askOut(page, name).click()
        await goesOut(page).click()
        await expect(main(page).getByRole('listitem')).toHaveCount(left)
        await expect(page.getByRole('heading', { level: 1 })).toBeFocused()
      }
    },
    { tv: about },
    { hasGuests: true },
  )
})

test.describe('with a disk that is full', () => {
  test.use({ expectedProblem: /^A removal was not kept/ })

  test('a removal that is not kept is said, and nothing is asked of the storage', async ({ page }) => {
    await withVault(page, async (address) => {
      await openDevice(page, address, 'Ancienne box')
      await act(page, 'openWhole')
      await act(page, 'refuseRemovals')
      await askOut(page, 'Ancienne box').click()
      await goesOut(page).click()
      await expect(sheet(page).getByRole('alert')).not.toBeEmpty()
      expect(await act(page, 'leaving')).toEqual({ pending: [], dropped: [], out: [] })
    })
  })
})

test('a browser that lost its place takes nobody out, and says how to come back', async ({ page }) => {
  await withVault(page, async (address) => {
    await openDevice(page, address, 'Ancienne box')
    await act(page, 'tellOut')
    await expect(askOut(page, 'Ancienne box')).toHaveCount(0)
    await openPage(page, address + screens.devices)
    await expect(main(page).getByRole('status').getByRole('link')).toHaveAttribute('href', screens.words.replace(/^.*#/, '#'))
  })
})

test('the question and the removals fit and are accessible in every language', async ({ page }) => {
  test.setTimeout(180_000)
  await withVault(
    page,
    async (address) => {
      await openDevice(page, address)
      await act(page, 'openWhole', true)
      await askOut(page, 'TV du salon').click()
      await goesOut(page).click()
      await expect(question(page)).toBeVisible()
      for (const language of languages) {
        await choose(page, 'language', language)
        await page.goto('about:blank')
        await openPage(page, address + screens.devices)
        await expect(page.locator('html')).toHaveAttribute('lang', language)
        await expect(main(page).getByRole('listitem')).toHaveCount(2)
        await expectToFit(page, `removals, ${language}`)
        await main(page).getByRole('listitem').getByRole('button').first().click()
        await expect(sheet(page)).toBeVisible()
        await expectToFit(page, `question, ${language}`)
      }
      for (const theme of ['dark', 'light']) {
        await choose(page, 'theme', theme)
        await page.reload()
        await expect(main(page).getByRole('listitem')).toHaveCount(2)
        await expectAccessible(page, theme)
        await main(page).getByRole('listitem').getByRole('button').first().click()
        await expect(sheet(page)).toBeVisible()
        await expectAccessible(page, `question, ${theme}`)
      }
      await page.reload()
      await expect(main(page).getByRole('listitem')).toHaveCount(2)
      await expectReached(page, 'devices with removals')
    },
    { tv: about },
    { hasGuests: true },
  )
})

test('the screens fit and are accessible in every language', async ({ page }) => {
  test.setTimeout(180_000)
  await withVault(
    page,
    async (address) => {
      for (const language of languages) {
        await choose(page, 'language', language)
        await page.goto('about:blank')
        await openPage(page, address + screens.devices)
        await expect(page.locator('html')).toHaveAttribute('lang', language)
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
