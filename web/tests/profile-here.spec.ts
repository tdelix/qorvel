import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, open, screenNames, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux'] }
const ofGroup = `${screens.list}/country/BE`
const top = (page: Page) => page.getByRole('banner')
const which = (page: Page) => top(page).getByRole('button')
const sheet = (page: Page) => page.getByRole('dialog', { name: 'Quel profil ouvrir ?' })

/** With as many profiles as there are `others`, and the first. */
const withVault = (page: Page, others: string[], use: (address: string) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + ofGroup)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [house] })
    await act(page, 'openLists')
    await expect(page.locator('.lines li b').first()).toBeVisible()
    await act(page, 'write', others.flatMap((name, at) => [{ record: `profile/p${at}`, field: 'name', value: name }, { record: `profile/p${at}`, field: 'created_at', value: at + 2 }]))
    await use(address)
  })
const visit = async (page: Page, address: string) => {
  await page.goto('about:blank')
  await openPage(page, address)
}

test('the profile is told at the top of every screen, and is changed from there for all of them', async ({ page }) => {
  await withVault(page, ['Enfants'], async (address) => {
    await act(page, 'write', [{ record: 'hidden/p0', element: 'channel/s0/0', isIn: true }])
    await visit(page, address + screens.manage)
    await expect(which(page)).toHaveText('Choisir un profil')
    await which(page).click()
    await sheet(page).getByRole('button', { name: 'Viewer' }).click()
    await expect(sheet(page)).toHaveCount(0)
    await expect(which(page), 'the focus is not lost').toBeFocused()
    await expect(which(page)).toHaveText('Viewer')
    for (const name of screenNames) {
      await open(page, address + screens[name])
      await expect(which(page), name).toHaveText('Viewer')
    }

    await visit(page, address + ofGroup)
    await expect(page.locator('.lines li')).toHaveCount(2)
    await top(page).getByRole('button', { name: 'Profil : Viewer. Changer de profil' }).click()
    await expect(sheet(page).getByRole('button', { pressed: true })).toHaveText('Viewer')
    await sheet(page).getByRole('button', { name: 'Enfants' }).click()
    // The list is that of the other one at once.
    await expect(page.locator('.lines li b')).toHaveText(['Fictive Deux'])
    await expect(which(page)).toBeFocused()
    await which(page).click()
    await sheet(page).getByRole('button', { name: 'Viewer' }).click()
    await expect(page.locator('.lines li b')).toHaveCount(2)
    // Kept for the next visit.
    await visit(page, address + screens.hidden)
    await expect(which(page)).toHaveText('Viewer')
  })
})

test('a profile alone is told, with nothing to change', async ({ page }) => {
  await withVault(page, [], async (address) => {
    await visit(page, address + screens.home)
    await expect(top(page)).toContainText('Viewer')
    await expect(which(page)).toHaveCount(0)
  })
})

test('nothing is told of a vault that was left', async ({ page }) => {
  await withVault(page, [], async () => {
    await expect(top(page)).toContainText('Viewer')
    await act(page, 'leave')
    await expect(top(page)).not.toContainText('Viewer')
  })
})

test('it is used from the keyboard and fits, whatever its length, in the five languages', async ({ page }) => {
  await withVault(page, ['Un profil au nom particulièrement long'], async (address) => {
    await page.evaluate(() => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', 'p0')))
    await visit(page, address + screens.manage)
    await which(page).focus()
    await page.keyboard.press('Enter')
    await expect(sheet(page)).toBeVisible()
    await expectAccessible(page, 'the choice of a profile')
    await page.keyboard.press('Escape')
    await expect(which(page)).toBeFocused()
    for (const language of languages) {
      await choose(page, 'language', language)
      for (const name of ['list', 'hidden', 'profileSettings', 'newCode'] as const) {
        await open(page, address + screens[name])
        await expect(top(page)).toContainText('particulièrement long')
        await expectToFit(page, `${name}, ${language}`)
      }
    }
  })
})

for (const [size, viewport] of [['phone', { width: 360, height: 740 }], ['computer', { width: 1280, height: 800 }]] as const) {
  test(`the profile at the top looks as validated, ${size}`, async ({ page }) => {
    await page.setViewportSize(viewport)
    await withVault(page, ['Enfants'], async (address) => {
      await page.evaluate(() => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', 'viewer')))
      await open(page, address + screens.manage)
      await expect(which(page)).toHaveText('Viewer')
      await expect(page).toHaveScreenshot(`profile-here-${size}.png`)
      await expectAccessible(page, size)
      await which(page).click()
      await expect(page).toHaveScreenshot(`profile-choice-${size}.png`)
    })
  })
}
