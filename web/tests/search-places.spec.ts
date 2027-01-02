import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, focused, screens, tabTo, test } from './checks.ts'
import { openLine } from './list/in-page.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Télé Fictive', ...Array.from({ length: 40 }, (_, at) => `Autre ${at + 1}`), 'Été Dernière'] }
const main = (page: Page) => page.getByRole('main')
const title = (page: Page) => page.getByRole('heading', { level: 1 })
const field = (page: Page) => page.getByRole('searchbox')
const status = (page: Page) => main(page).locator('p[role=status]')
const places = (page: Page) => page.locator('.found li a')
const place = (page: Page, name: string) => places(page).filter({ has: page.locator('b').getByText(name, { exact: true }) })
const kinds = (page: Page) => main(page).getByRole('heading', { level: 2 })
const opener = (page: Page, name: string) => page.locator('.lines li', { hasText: name }).locator('.open')
const nav = (page: Page, name: string) => page.getByRole('navigation').getByRole('link', { name })

const withVault = (page: Page, use: (address: string) => Promise<void>, channels: (string | { name: string; country: string })[] = house.channels) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, `${address}${screens.list}/country/BE`)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [{ ...house, channels }] })
    await act(page, 'openLists')
    await expect(page.locator('.lines li b').first()).toBeVisible({ timeout: 60_000 })
    await use(address)
  })
const openSearch = async (page: Page, address: string) => {
  await page.goto('about:blank')
  await openPage(page, address + screens.search)
}

test('a channel that shows is found without its accents, opens where it is in the list, and the arrow leads back to what was typed', async ({ page }) => {
  await withVault(page, async (address) => {
    await openSearch(page, address)
    await field(page).fill('ETE')
    await expect(places(page)).toHaveText(['Été DernièreBelgique · Infos'])
    await place(page, 'Été Dernière').click()
    await expect(title(page)).toHaveText('Belgique')
    await expect(page.locator('.lines li b', { hasText: 'Été Dernière' })).toBeInViewport({ ratio: 1 })
    await expect(opener(page, 'Été Dernière')).toBeFocused()

    await page.getByRole('link', { name: 'Retour' }).click()
    await expect(title(page)).toHaveText('Recherche')
    await expect(field(page)).toHaveValue('ETE')
    await expect(place(page, 'Été Dernière')).toBeFocused()
    // From the icon as well, ready to type on.
    await place(page, 'Été Dernière').click()
    await expect(title(page)).toHaveText('Belgique')
    await nav(page, 'Recherche').click()
    await expect(field(page)).toHaveValue('ETE')
    await expect(field(page)).toBeFocused()
    // From anywhere else, it is another search.
    await nav(page, 'Gérer').click()
    await nav(page, 'Recherche').click()
    await expect(field(page)).toHaveValue('')
    await expect(status(page)).toHaveText('')
  })
})

test('coming back does not take the field away from whoever types in it already', async ({ page }) => {
  await withVault(page, async (address) => {
    await openSearch(page, address)
    await field(page).fill('ETE')
    await place(page, 'Été Dernière').click()
    await expect(opener(page, 'Été Dernière')).toBeFocused()
    await page.getByRole('link', { name: 'Retour' }).evaluate(async (back: HTMLElement) => {
      back.click()
      const its = document.querySelector<HTMLInputElement>('form.search > input')!
      while (document.activeElement !== its) {
        its.focus()
        await new Promise((resolve) => setTimeout(resolve))
      }
    })
    await expect(place(page, 'Été Dernière')).toBeVisible()
    await expect(field(page)).toBeFocused()
  })
})

test('a country, a theme and a group open their page of the list, however it is ranked', async ({ page }) => {
  await withVault(page, async (address) => {
    await act(page, 'write', [
      { record: 'personal_group/viewer/a', field: 'name', value: 'Informations du soir' },
      { record: 'personal_group/viewer/a', field: 'position', value: 'V' },
    ])
    await openSearch(page, address)
    await field(page).fill('inf')
    await expect(kinds(page)).toHaveText(['Thèmes · 1', 'Groupes · 1'])
    await place(page, 'Infos').click()
    await expect(title(page)).toHaveText('Infos')
    await expect(title(page)).toBeFocused()
    expect(await page.evaluate(() => localStorage.getItem('qorvel.ranking.viewer'))).toBeNull()

    await page.goBack()
    await place(page, 'Informations du soir').click()
    await expect(title(page)).toHaveText('Informations du soir')
    await expect(title(page)).toBeFocused()

    await page.goBack()
    await field(page).fill('belg')
    await expect(places(page)).toHaveText(['Belgique43 chaînes'])
    await page.evaluate(() => localStorage.setItem('qorvel.ranking.viewer', 'theme'))
    await place(page, 'Belgique').click()
    await expect(page.locator('.lines li').first()).toBeVisible()
    await expect(title(page)).toHaveText('Belgique')
    await expect(title(page)).toBeFocused()
  })
})

test('a playlist and a setting are found and opened', async ({ page }) => {
  await withVault(page, async (address) => {
    await openLine(page, 'Fictive Une')
    await page.getByRole('dialog').getByRole('button', { name: 'Ajouter à une playlist…' }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Nouvelle playlist' }).click()
    await page.getByRole('textbox').fill('Dimanche')
    await page.keyboard.press('Enter')
    await expect(page.locator('.told')).toContainText('Dimanche')
    await openSearch(page, address)
    await field(page).fill('dim')
    await expect(places(page)).toHaveText(['Dimanche1 chaîne'])
    await place(page, 'Dimanche').click()
    await expect(title(page)).toHaveText('Playlists')
    await expect(page.locator('.channels').getByRole('heading', { name: 'Dimanche' })).toBeFocused()

    await page.getByRole('link', { name: 'Retour' }).click()
    await field(page).fill('sous')
    await expect(places(page)).toHaveText(['Sous-titresLecture'])
    await place(page, 'Sous-titres').click()
    await expect(title(page)).toHaveText('Réglages du profil')
    await expect(main(page).getByRole('button', { name: /^Sous-titres/ })).toBeFocused()
    await page.getByRole('link', { name: 'Retour' }).click()
    for (const [typed, name] of [['appar', 'Appareils'], ['sour', 'Sources']] as const) {
      await field(page).fill(typed)
      await place(page, name).click()
      await expect(title(page)).toHaveText(name)
      await page.getByRole('link', { name: 'Retour' }).click()
    }
    // Those of this browser are chosen in the settings, where the search leads to them.
    for (const [typed, name, first] of [['langue du', 'Langue du site', 'English'], ['apparence du', 'Apparence du site', 'Sombre']] as const) {
      await field(page).fill(typed)
      await place(page, name).click()
      await expect(title(page)).toHaveText('Réglages')
      await expect(main(page).getByRole('button', { name: first })).toBeFocused()
      await page.getByRole('link', { name: 'Retour' }).click()
    }
  })
})

test('the channels of a long list are told by their number, with a way to each kind', async ({ page }) => {
  await withVault(page, async (address) => {
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'channel/s0/1', isIn: true }])
    await openSearch(page, address)
    await field(page).fill('a')
    const jumps = page.getByRole('group', { name: 'Aller à' }).getByRole('button')
    await expect(jumps).toHaveText([/^Réglages · /, 'Chaînes · 40'])
    await field(page).fill('t')
    await expect(jumps).toHaveText(['Réglages · 1', 'Éléments masqués · 1'])
    await jumps.last().click()
    await expect(page.getByRole('heading', { name: 'Éléments masqués · 1' })).toBeFocused()
  })
})

test('the profile of a child finds neither what is for adults nor the settings that ask for the PIN', async ({ page }) => {
  await withVault(page, async (address) => {
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await openSearch(page, address)
    for (const typed of ['sources', 'appareils', 'coffre', 'elements masques', 'changer le code']) {
      await field(page).fill(typed)
      await expect(status(page), typed).toHaveText('Aucun résultat')
    }
    await field(page).fill('sous')
    await expect(places(page)).toHaveText(['Sous-titresLecture'])
    await field(page).fill('fictive')
    await expect(places(page).locator('b')).toHaveText(['Fictive Une', 'Télé Fictive'])
  })
})

test('a browser of no vault finds its own settings', async ({ page }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.search)
    await field(page).fill('langue')
    await expect(places(page)).toHaveText(['Langue du siteFrançais'])
    await field(page).fill('sources')
    await expect(status(page)).toHaveText('Aucun résultat')
  })
})

test('no letter waits for 50 000 channels', async ({ page }) => {
  test.setTimeout(300_000)
  const channels = Array.from({ length: 50_000 }, (_, at) => `Fictive ${at + 1}`)
  await withVault(
    page,
    async () => {
      await nav(page, 'Recherche').click()
      // As a phone is.
      const slowed = await page.context().newCDPSession(page)
      await slowed.send('Emulation.setCPUThrottlingRate', { rate: 4 })
      await field(page).fill('dernier')
      await expect(status(page)).toHaveText('Aucun résultat', { timeout: 60_000 })
      const waits = await field(page).evaluate(async (its: HTMLInputElement) => {
        const waited: number[] = []
        for (const typed of ['f', 'fi', 'fic', 'fict', 'fictive 4', 'fictive 49999']) {
          const from = performance.now()
          its.value = typed
          its.dispatchEvent(new Event('input', { bubbles: true }))
          await new Promise((drawn) => requestAnimationFrame(() => setTimeout(drawn)))
          waited.push(Math.round(performance.now() - from))
          await new Promise((next) => setTimeout(next, 120))
        }
        return waited
      })
      expect(Math.max(...waits), `${waits}`).toBeLessThan(200)
      await expect(places(page).locator('b')).toHaveText(['Fictive 49999'], { timeout: 30_000 })
    },
    channels,
  )
})

/** How long the page did not answer, each time that it was for long, from then on. */
const watchFreezes = (page: Page) =>
  page.evaluate(() => {
    const freezes: number[] = []
    Object.assign(globalThis, { freezes })
    new PerformanceObserver((list) => void freezes.push(...list.getEntries().map(({ duration }) => duration))).observe({ type: 'longtask' })
  })
const freezes = (page: Page) => page.evaluate(() => (globalThis as unknown as { freezes: number[] }).freezes)

test('the search opens without freezing on 50 000 channels, half of them in countries that are hidden, and a sending has nothing of it read again', async ({ page }) => {
  test.setTimeout(300_000)
  const countries = ['BE', 'FR', 'NL', 'DE', 'ES', 'IT', 'PT', 'GB']
  const channels = Array.from({ length: 50_000 }, (_, at) => ({ name: `Fictive ${at + 1}`, country: countries[at % 8]! }))
  await withVault(
    page,
    async () => {
      await act(page, 'write', ['FR', 'DE', 'IT', 'GB'].map((code) => ({ record: 'hidden/viewer', element: `country/${code}`, isIn: true })))
      await nav(page, 'Gérer').click()
      const slowed = await page.context().newCDPSession(page)
      await slowed.send('Emulation.setCPUThrottlingRate', { rate: 4 })
      await watchFreezes(page)
      await nav(page, 'Recherche').click()
      await field(page).fill('fictive 49998')
      await expect(page.locator('.hidden li b')).toHaveText(['Fictive 49998'], { timeout: 120_000 })
      const opening = await freezes(page)
      const [longest = 0, second = 0] = opening.toSorted((one, other) => other - one)
      // The list itself is made at once, as on its own screen: nothing else is. A slow machine is long for each, so they are held against one another.
      expect(second, `${opening}`).toBeLessThan(Math.max(500, longest * 0.65))
      // What is no longer cut is one with the list: that freeze is then nearly all there is.
      expect(longest, `${opening}`).toBeLessThan(Math.max(500, opening.reduce((sum, one) => sum + one, 0) * 0.65))
      await page.waitForTimeout(3_000)
      const before = (await freezes(page)).length
      await act(page, 'openLists')
      await page.waitForTimeout(8_000)
      const sent = (await freezes(page)).slice(before)
      expect(Math.max(0, ...sent), `${sent}`).toBeLessThan(200)
    },
    channels,
  )
})

test('it is used from the keyboard, and fits in the five languages', async ({ page }) => {
  await withVault(page, async (address) => {
    await openSearch(page, address)
    await field(page).fill('f')
    await expect(place(page, 'Fictive Une')).toBeVisible()
    await expectAccessible(page, 'the places')
    await page.getByRole('link', { name: 'Accueil' }).focus()
    await tabTo(page, 'Fictive UneBelgique · Infos')
    expect(await focused(page)).toMatchObject({ isSeen: true })
    await page.keyboard.press('Enter')
    await expect(opener(page, 'Fictive Une')).toBeFocused()

    for (const language of languages) {
      await choose(page, 'language', language)
      await openSearch(page, address)
      for (const typed of ['f', 's']) {
        await field(page).fill(typed)
        await expect(status(page)).toHaveText(/^\d/)
        await expectToFit(page, `the search of ${typed}, ${language}`)
      }
    }
  })
})

for (const [size, viewport] of [['phone', { width: 360, height: 740 }], ['computer', { width: 1280, height: 800 }]] as const) {
  test(`the search of everything looks as validated, ${size}`, async ({ page }) => {
    await page.setViewportSize(viewport)
    await withVault(page, async (address) => {
      await act(page, 'write', [{ record: 'hidden/viewer', element: 'channel/s0/1', isIn: true }])
      await openSearch(page, address)
      await field(page).fill('fictive')
      await expect(page.locator('.hidden li')).toHaveCount(1)
      await page.evaluate(() => document.fonts.ready)
      await expect(page).toHaveScreenshot(`search-everything-${size}.png`, { caret: 'hide' })
      await expectAccessible(page, size)
    })
  })
}
