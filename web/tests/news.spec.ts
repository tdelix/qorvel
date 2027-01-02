import { expect, type Page } from '@playwright/test'
import { pbkdf2Sync } from 'node:crypto'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectReached, expectToFit, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux', 'Fictive Trois'] }
const main = (page: Page) => page.getByRole('main')
const nav = (page: Page, name: string) => page.getByRole('navigation').getByRole('link', { name }).click()
const see = (page: Page) => main(page).getByRole('link', { name: 'Voir ce qui a changé' })
const button = (page: Page, name: string) => main(page).getByRole('button', { name, exact: true })
const told = (page: Page) => page.locator('.told')
const section = (page: Page, name: string) => main(page).getByRole('region', { name: new RegExp(name) })
const names = (page: Page, name: string) => section(page, name).locator('li b')
const none = 'Aucune chaîne arrivée ni partie'

const withVault = (page: Page, use: (address: string) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await page.clock.setFixedTime(new Date('2026-12-28T15:00:00'))
    await openPage(page, `${address}${screens.list}/country/BE`)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [house] })
    await act(page, 'openLists')
    await expect(page.locator('.lines li b')).toHaveText(house.channels)
    await use(address)
  })
/** The list is opened, and closed. */
const lookAtList = async (page: Page, last: string) => {
  await act(page, 'openLists')
  await nav(page, 'Liste')
  await page.getByRole('link', { name: /^Belgique/ }).click()
  await expect(page.locator('.lines li b').last()).toHaveText(last)
  await nav(page, 'Accueil')
}

test('Home tells when the lists changed, and nothing new on a first visit', async ({ page }) => {
  await withVault(page, async (address) => {
    await nav(page, 'Accueil')
    await expect(main(page)).toContainText('MaisonDernière modification : 26 déc. 2026')
    await expect(see(page)).toHaveCount(0)
    await openPage(page, address + screens.news)
    await expect(main(page)).toContainText(none)
    await expect(main(page).getByRole('button')).toHaveCount(0)
  })
})

test('two deposits between two visits are one change, that keeping all ends', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'deposit', ['Fictive Une', 'Fictive Deux', 'Fictive Trois', 'De passage'], 1)
    await lookAtList(page, 'De passage')
    await act(page, 'deposit', ['Fictive Une', 'Fictive Deux', 'Commune', 'Commune neuve'], 0)
    // Home knows it before the list is read.
    await nav(page, 'Gérer')
    await nav(page, 'Accueil')
    await see(page).click()
    await expect(names(page, 'Nouvelles chaînes')).toHaveText(['Commune', 'Commune neuve'])
    await expect(names(page, 'Chaînes disparues')).toHaveText(['Fictive Trois'])
    await expect(main(page)).toContainText('Dernière modification : 15:00Comparée à celle du 26 déc. 2026')
    await button(page, 'Tout garder').click()
    await expect(told(page)).toContainText('Les nouvelles chaînes restent dans la liste.')
    await expect(button(page, 'Tout garder')).toHaveCount(0)
    expect(await act(page, 'hiddenItems')).toEqual([])
    await nav(page, 'Accueil')
    await expect(main(page)).toContainText('Dernière modification')
    await expect(see(page)).toHaveCount(0)
    await nav(page, 'Liste')
    await page.goBack()
    await expect(see(page)).toHaveCount(0)
  })
})

test('hiding all of them hides the new channels alone, and is taken back', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'channel/s0/1', isIn: true }])
    await act(page, 'deposit', [...house.channels, 'Commune', 'Commune neuve'])
    await nav(page, 'Accueil')
    await see(page).click()
    await button(page, 'Tout masquer').click()
    await expect(told(page)).toContainText('2 chaînes masquées')
    expect((await act(page, 'hiddenItems')).sort()).toEqual(['channel/s0/1', 'channel/s0/Commune', 'channel/s0/Commune neuve'])
    await expect(section(page, 'Nouvelles chaînes').locator('li').first()).toContainText('Masquée')
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Annulé')
    expect(await act(page, 'hiddenItems')).toEqual(['channel/s0/1'])
  })
})

test('a source that was renewed, whose channels have other keys, brings nothing new', async ({ page }) => {
  await withVault(page, async (address) => {
    await act(page, 'deposit', house.channels, 0, 500)
    await nav(page, 'Accueil')
    await expect(main(page)).toContainText('Dernière modification : 15:00')
    await page.waitForTimeout(500)
    await expect(see(page)).toHaveCount(0)
    await page.evaluate((hash) => void (location.hash = hash), screens.news.slice(1))
    await expect(main(page)).toContainText(none)
    expect(address).toBeTruthy()
  })
})

const quality = (quality: string, rank: number, more = {}) => ({ name: `Fictive X ${quality}`, under: quality, line: 'x', quality, rank, ...more })
test('another quality of a channel that was there already is told to be so, and is not hidden with that one', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'deposit', [...house.channels, quality('HD', 4)], 1)
    await lookAtList(page, 'Fictive X HD')
    await see(page).click()
    await button(page, 'Tout garder').click()
    await expect(button(page, 'Tout garder')).toHaveCount(0)
    await act(page, 'deposit', [...house.channels, quality('HD', 4), quality('4K', 1), 'Commune'])
    await nav(page, 'Accueil')
    await see(page).click()
    await expect(names(page, 'Nouvelles chaînes')).toHaveText(['Fictive X 4K', 'Commune'])
    await expect(section(page, 'Nouvelles chaînes').locator('li').first()).toContainText('Autre qualité d’une chaîne déjà là')
    await button(page, 'Tout masquer').click()
    await expect(told(page)).toContainText('1 chaîne masquée')
    expect(await act(page, 'hiddenItems')).toEqual(['channel/s0/Commune'])
  })
})

test('what came is not hidden when another device has it led by another quality meanwhile', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'channel/s0/4K', isIn: true }])
    await act(page, 'deposit', [...house.channels, quality('HD', 4), quality('4K', 1)])
    await nav(page, 'Accueil')
    await see(page).click()
    await expect(button(page, 'Tout masquer')).toBeVisible()
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'channel/s0/4K', isIn: false }])
    await button(page, 'Tout masquer').click()
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    expect(await act(page, 'hiddenItems')).toEqual([])
    await expect(button(page, 'Tout masquer')).toBeVisible()
  })
})

test('what came is not hidden with an older quality that joined it while the PIN was asked for', async ({ page }) => {
  await withVault(page, async () => {
    const [salt, pin] = ['5'.repeat(32), '2468']
    const kid = { name: 'Petit', created_at: 2, is_child: 1, pin_hash: pbkdf2Sync(pin, Buffer.from(salt, 'hex'), 10_000, 32, 'sha256').toString('hex'), pin_salt: salt }
    await act(page, 'deposit', [...house.channels, quality('SD', 8)], 1)
    await lookAtList(page, 'Fictive X SD')
    await see(page).click()
    await button(page, 'Tout garder').click()
    await expect(button(page, 'Tout garder')).toHaveCount(0)
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'channel/s0/SD', isIn: true }, ...Object.entries(kid).map(([field, value]) => ({ record: 'profile/kid', field, value }))])
    await act(page, 'deposit', [...house.channels, quality('SD', 8), quality('HD', 4)])
    await nav(page, 'Accueil')
    await see(page).click()
    await button(page, 'Viewer').click()
    await expect(names(page, 'Nouvelles chaînes')).toHaveText(['Fictive X HD'])
    await button(page, 'Tout masquer').click()
    await expect(page.getByRole('dialog')).toContainText('PIN')
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'channel/s0/SD', isIn: false }])
    await page.getByRole('dialog').getByLabel('Code PIN', { exact: true }).fill(pin)
    await page.getByRole('dialog').getByRole('button', { name: 'Valider' }).click()
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    expect(await act(page, 'hiddenItems')).toEqual([])
  })
})

test('a quality of a channel that is adult by another one is not told', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'deposit', [...house.channels, quality('HD', 4, { adult: true }), quality('4K', 1), 'Commune'])
    await nav(page, 'Accueil')
    await see(page).click()
    await expect(names(page, 'Nouvelles chaînes')).toHaveText(['Commune'])
    await expect(main(page)).toContainText('Nouvelles chaînes · 1')
  })
})

test('Home tells of nothing when no channel came nor went', async ({ page }) => {
  await withVault(page, async () => {
    // In another order, one under another name, one that is adult having come.
    await act(page, 'deposit', [{ name: 'Fictive Deux', under: '1' }, { name: 'Fictive Une HD', under: '0' }, { name: 'Fictive Trois', under: '2' }, { name: 'Fictive X', under: 'x', adult: true }])
    await nav(page, 'Accueil')
    await expect(main(page)).toContainText('Dernière modification : 15:00')
    await page.waitForTimeout(500)
    await expect(see(page)).toHaveCount(0)
  })
})

const withKid = (kid: object[] = []) => [{ record: 'profile/kid', field: 'name', value: 'Enfants' }, { record: 'profile/kid', field: 'created_at', value: 2 }, { record: 'profile/kid', field: 'is_child', value: 1 }, ...kid] as never
const openProfile = async (page: Page, name: string) => {
  await page.getByRole('banner').getByRole('button').click()
  await page.getByRole('dialog').getByRole('button', { name }).click()
}
test('each profile answers for itself alone', async ({ page }) => {
  await withVault(page, async (address) => {
    await act(page, 'write', withKid())
    await page.evaluate(() => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', 'kid')))
    await page.goto('about:blank')
    await openPage(page, address + screens.list)
    await act(page, 'openLists')
    await act(page, 'deposit', [...house.channels, 'Commune'], 1)
    await nav(page, 'Accueil')
    await see(page).click()
    await button(page, 'Tout garder').click()
    await expect(told(page)).toContainText('Les nouvelles chaînes restent')
    await nav(page, 'Accueil')
    await expect(main(page)).toContainText('Dernière modification')
    await expect(see(page)).toHaveCount(0)
    await openProfile(page, 'Viewer')
    await see(page).click()
    await expect(names(page, 'Nouvelles chaînes')).toHaveText(['Commune'])
    // What comes next is told to each from what it knew.
    await act(page, 'deposit', [...house.channels, 'Commune', 'Commune neuve'])
    await nav(page, 'Accueil')
    await see(page).click()
    await expect(names(page, 'Nouvelles chaînes')).toHaveText(['Commune', 'Commune neuve'])
    await openProfile(page, 'Enfants')
    await expect(names(page, 'Nouvelles chaînes')).toHaveText(['Commune neuve'])
  })
})

test('a child is not told the name of what came where its profile hides it', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }, { record: 'hidden/viewer', element: 'country/FR', isIn: true }])
    await act(page, 'deposit', [...house.channels, { name: 'Commune cachée', under: 'fr', country: 'FR' }])
    await nav(page, 'Accueil')
    await expect(main(page)).toContainText('Dernière modification : 15:00')
    await page.waitForTimeout(500)
    await expect(see(page)).toHaveCount(0)
    await act(page, 'deposit', [...house.channels, { name: 'Commune cachée', under: 'fr', country: 'FR' }, 'Commune'])
    await nav(page, 'Gérer')
    await nav(page, 'Accueil')
    await see(page).click()
    await expect(names(page, 'Nouvelles chaînes')).toHaveText(['Commune'])
    await expect(main(page)).not.toContainText('cachée')
  })
})

test('taking back what was answered gives the news back, with what can be done of them', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'deposit', [...house.channels, 'Commune'])
    await nav(page, 'Accueil')
    await see(page).click()
    for (const name of ['Tout masquer', 'Tout garder']) {
      await button(page, name).click()
      await expect(button(page, name)).toHaveCount(0)
      await told(page).getByRole('button', { name: 'Annuler' }).click()
      await expect(told(page)).toHaveText('Annulé')
      await expect(button(page, name)).toBeVisible()
      expect(await act(page, 'hiddenItems')).toEqual([])
    }
    await nav(page, 'Accueil')
    await expect(see(page)).toBeVisible()
  })
})

test('a child hides them without a way back', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await act(page, 'deposit', [...house.channels, 'Commune'])
    await nav(page, 'Accueil')
    await see(page).click()
    await button(page, 'Tout masquer').click()
    await expect(told(page)).toContainText('1 chaîne masquée')
    await expect(told(page).getByRole('button')).toHaveCount(0)
  })
})

test('what changed is used from the keyboard, and fits in the five languages', async ({ page }) => {
  await withVault(page, async (address) => {
    const [, ...rest] = house.channels
    await act(page, 'deposit', [...rest, 'Commune au nom particulièrement long pour un téléphone étroit'])
    await nav(page, 'Accueil')
    await see(page).click()
    await expect(names(page, 'Nouvelles chaînes')).toHaveCount(1)
    // The storage goes with the page: what it gave is there still, and so is what the user knew.
    for (const language of languages) {
      await choose(page, 'language', language)
      for (const screen of ['home', 'news'] as const) {
        await page.goto('about:blank')
        await openPage(page, address + screens[screen])
        await expect(main(page).locator(screen === 'home' ? 'a.row' : '.found li').first()).toBeVisible()
        await expectToFit(page, `${screen}, ${language}`)
      }
    }
    await expectReached(page, 'what changed')
  })
})

for (const [size, viewport] of [['phone', { width: 360, height: 740 }], ['computer', { width: 1280, height: 800 }]] as const) {
  test(`what changed looks as validated, ${size}`, async ({ page }) => {
    await page.setViewportSize(viewport)
    await withVault(page, async () => {
      const [, ...rest] = house.channels
      await act(page, 'deposit', [...rest, 'Commune', 'Commune neuve'])
      await nav(page, 'Accueil')
      await expect(see(page)).toBeVisible()
      await page.evaluate(() => document.fonts.ready)
      await expect(page).toHaveScreenshot(`home-lists-${size}.png`)
      await expectAccessible(page, `home, ${size}`)
      await see(page).click()
      await expect(names(page, 'Nouvelles chaînes')).toHaveCount(2)
      await expect(page).toHaveScreenshot(`news-${size}.png`)
      await expectAccessible(page, size)
    })
  })
}
