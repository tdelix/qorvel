import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { entries, group, groups, line, lines, names, openGroup, openLine, sheet, thumb, tick, title, titles, told, undo } from './list/in-page.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const at = (name: string, country: string, theme = 'news', more = {}) => ({ name, country, theme, ...more })
const house = { name: 'Maison', isPublished: true, channels: [at('Fictive Une', 'BE'), at('Fictive Deux', 'BE'), at('Fictive Trois', 'BE', 'sport'), at('Française Une', 'FR'), at('Française Deux', 'FR'), at('Française Sport', 'FR', 'sport'), at('Néerlandaise', 'NL')] }
const main = (page: Page) => page.getByRole('main')
const nav = (page: Page, name: string) => page.getByRole('navigation').getByRole('link', { name })
const about = (page: Page) => lines(page).evaluateAll((all) => all.map((one) => [one.querySelector('b')!.textContent, one.querySelector('small')?.textContent ?? '']))
const eye = (page: Page, name: string) => page.locator('.lines li, .groups li').filter({ has: page.getByText(name, { exact: true }) }).locator('.eye')
const flip = (page: Page) => thumb(page).nth(1)
const show = async (page: Page, name: string) => {
  await thumb(page).first().click()
  await sheet(page).getByRole('button', { name, exact: true }).click()
}

const withVault = (page: Page, use: (address: string) => Promise<void>, channels: (typeof house.channels)[number][] = house.channels) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await page.clock.setFixedTime(new Date('2026-12-28T15:00:00'))
    await openPage(page, address + screens.list)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [{ ...house, channels }] })
    await act(page, 'openLists')
    await expect(groups(page).first()).toBeVisible()
    await use(address)
  })
const openAt = async (page: Page, address: string) => {
  // As a first visit would: what was written since is read.
  await page.goto('about:blank')
  await openPage(page, address)
}
const hide = async (page: Page, items: string[], isIn = true) => {
  for (const element of items) await act(page, 'write', [{ record: element.startsWith('movie_') || element.startsWith('series_') ? 'hidden_categories/viewer' : 'hidden/viewer', element, isIn }])
  // The page that is open reads it.
  await act(page, 'openLists')
}
const beChild = (page: Page) => act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])

test('the eye of a channel hides it, and it is found again among what is hidden', async ({ page }) => {
  await withVault(page, async () => {
    await openGroup(page, 'Belgique')
    await expect(flip(page)).toHaveText('Masquées 0')
    await expect(eye(page, 'Fictive Une')).toHaveAccessibleName('Masquer Fictive Une')
    await tick(page, 'Fictive Deux')
    await eye(page, 'Fictive Une').click()
    await expect(told(page)).toContainText('Chaîne masquée : Fictive Une')
    await expect(names(page)).toHaveText(['Fictive Deux', 'Fictive Trois'])
    // What is ticked stays so.
    await expect(line(page, 'Fictive Deux').getByRole('checkbox')).toBeChecked()
    await undo(page).click()
    await expect(names(page)).toHaveText(['Fictive Une', 'Fictive Deux', 'Fictive Trois'])
    await eye(page, 'Fictive Une').click()
    await tick(page, 'Fictive Deux')
    await expect(flip(page)).toHaveText('Masquées 1')

    await flip(page).click()
    await expect(thumb(page).first()).toHaveText('Masquées 1')
    await expect.poll(() => about(page)).toEqual([['Fictive Une', '']])
    await expect(eye(page, 'Fictive Une')).toHaveAccessibleName('Réafficher Fictive Une')
    await show(page, 'Toutes')
    await expect.poll(() => about(page)).toEqual([['Fictive Une', 'Masquée'], ['Fictive Deux', ''], ['Fictive Trois', '']])
    await eye(page, 'Fictive Une').click()
    await expect(told(page)).toContainText('Réaffiché : Fictive Une')
    await expect.poll(() => about(page)).toEqual([['Fictive Une', ''], ['Fictive Deux', ''], ['Fictive Trois', '']])
    await flip(page).click()
    await expect(main(page)).toContainText('Rien n’est masqué ici.')
    await undo(page).click()
    await expect(names(page)).toHaveText(['Fictive Une'])
    // By its icon, the list is what shows.
    await nav(page, 'Liste').click()
    await expect(thumb(page).first()).toHaveText('Affichées')
    await expect.poll(() => titles(page)).toEqual(['Belgique', 'France', 'Pays-Bas'])
  })
})

test('the last thing that was hidden comes first, or each in its group', async ({ page }) => {
  await withVault(page, async () => {
    await hide(page, ['channel/s0/1', 'country/FR', 'channel/s0/6'])
    await flip(page).click()
    await expect(flip(page)).toHaveText('Affichées')
    const today = '15:00'
    await expect.poll(() => about(page)).toEqual([
      ['Néerlandaise', `Pays-Bas · Infos · ${today}`],
      ['France', `Pays · 3 chaînes · ${today}`],
      ['Fictive Deux', `Belgique · Infos · ${today}`],
    ])
    await expect(thumb(page).first()).toHaveText('Masquées 5')
    await expectAccessible(page, 'by date')
    await thumb(page).nth(2).click()
    await sheet(page).getByRole('button', { name: 'Par groupe' }).click()
    await expect.poll(() => titles(page)).toEqual(['Belgique', 'France', 'Pays-Bas'])
    await expect(group(page, 'France').locator('small')).toHaveText('3')
    // The eye of a country that is hidden shows all of it again.
    await eye(page, 'France').click()
    await expect(told(page)).toContainText('Réaffiché : France')
    await expect.poll(() => titles(page)).toEqual(['Belgique', 'Pays-Bas'])
    await openGroup(page, 'Belgique')
    await expect(names(page)).toHaveText(['Fictive Deux'])
  })
})

test('a channel that is hidden with its country says so, and comes back alone or with it', async ({ page }) => {
  await withVault(page, async () => {
    await eye(page, 'France').click()
    await expect(told(page)).toContainText('Pays masqué : France')
    await expect.poll(() => titles(page)).toEqual(['Belgique', 'Pays-Bas'])
    await show(page, 'Toutes')
    await openGroup(page, 'France')
    await expect.poll(() => about(page)).toEqual([['Française Une', 'Masquée avec France'], ['Française Deux', 'Masquée avec France'], ['Française Sport', 'Masquée avec France']])
    await eye(page, 'Française Une').click()
    await expect(sheet(page)).toContainText('Masquée avec France')
    expect(await entries(page)).toEqual([expect.stringMatching(/^Réafficher cette chaîne seuleReviennent aussi les chaînes du même thème/), 'Réafficher tout : France3 chaînes'])
    await sheet(page).getByRole('button', { name: 'seule' }).click()
    await expect(told(page)).toContainText('Réaffiché : Française Une')
    await expect.poll(() => about(page)).toEqual([['Française Une', ''], ['Française Deux', 'Masquée'], ['Française Sport', 'Masquée avec France · Sport']])
    expect((await act(page, 'hiddenItems')).sort()).toEqual(['channel/s0/4', 'country_theme/FR/sport'])
    await undo(page).click()
    await expect(told(page)).toHaveText('Annulé')
    expect(await act(page, 'hiddenItems')).toEqual(['country/FR'])
    // From the line itself as well.
    await openLine(page, 'Française Deux')
    await sheet(page).getByRole('button', { name: 'Réafficher tout' }).click()
    await expect.poll(() => about(page)).toEqual([['Française Une', ''], ['Française Deux', ''], ['Française Sport', '']])
    expect(await act(page, 'hiddenItems')).toEqual([])
  })
})

test('whoever shows a channel again alone is told that those for adults stay hidden, where there are some', async ({ page }) => {
  const stay = 'Les chaînes pour adultes restent masquées. Elles se réaffichent sur la TV.'
  await withVault(page, async () => {
    await hide(page, ['country/FR', 'country/BE'])
    await show(page, 'Toutes')
    for (const [country, channel, isTold] of [['France', 'Française Une', true], ['Belgique', 'Fictive Une', false]] as const) {
      await openGroup(page, country)
      await eye(page, channel).click()
      await expect(sheet(page)).toContainText('Reviennent aussi')
      await expect(sheet(page).getByText(stay)).toHaveCount(isTold ? 1 : 0)
      await expect(sheet(page)).not.toContainText('Interdite')
      await page.keyboard.press('Escape')
      await page.getByRole('link', { name: 'Retour' }).click()
      await show(page, 'Toutes')
    }
  }, [...house.channels, at('Interdite', 'FR', 'news', { adult: true })])
})

test('what is to stay hidden is what is there when it is asked, not when it was drawn', async ({ page }) => {
  await withVault(page, async () => {
    await hide(page, ['country/FR'])
    await show(page, 'Toutes')
    await openGroup(page, 'France')
    await eye(page, 'Française Une').click()
    // The page does not know of it yet.
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'theme/news', isIn: true }])
    await sheet(page).getByRole('button', { name: 'seule' }).click()
    await expect(told(page)).toContainText('Réaffiché : Française Une')
    await expect.poll(async () => (await about(page))[0]).toEqual(['Française Une', ''])
    expect(await act(page, 'hiddenItems')).toEqual(expect.arrayContaining(['channel/s0/4', 'country_theme/BE/news', 'country_theme/NL/news', 'country_theme/FR/sport']))
  })
})

test('the adult channels of a country stay hidden when one comes back alone, and nothing tells of them', async ({ page }) => {
  await withVault(
    page,
    async () => {
      await hide(page, ['country/FR'])
      await show(page, 'Toutes')
      await openGroup(page, 'France')
      await eye(page, 'Française Une').click()
      await expect(sheet(page)).toContainText('3 chaînes')
      await sheet(page).getByRole('button', { name: 'seule' }).click()
      await expect(told(page)).toContainText('Réaffiché : Française Une')
      expect(await act(page, 'hiddenItems')).toContain('channel/s0/7')
      await flip(page).click()
      await expect(main(page)).not.toContainText('Interdite')
    },
    [...house.channels, at('Interdite', 'FR', 'news', { adult: true })],
  )
})

test('how many are hidden is not told before it is known, nor a group said to be gone before the lists came', async ({ page }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.list)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [house, { name: 'Autre', isPublished: true, channels: [at('Suisse', 'CH')] }] })
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'country/FR', isIn: true }])
    await page.evaluate(() => {
      const all = ((window as never as { counts: string[] }).counts = [] as string[])
      new MutationObserver(() => all.push(document.querySelector('.thumb button:nth-child(2)')?.textContent ?? '')).observe(document.body, { childList: true, subtree: true, characterData: true })
    })
    // The second one is asked for, and does not come.
    await act(page, 'openLists', 1)
    await expect(flip(page)).toHaveText('Masquées 3')
    expect(await page.evaluate(() => (window as never as { counts: string[] }).counts)).not.toContain('Masquées 0')
    await expect(main(page)).toContainText('Autre')
    await page.evaluate(() => (location.hash = '#/list/country/CH'))
    void act(page, 'openLists', 0)
    await expect(main(page)).toContainText('Réception des chaînes…')
    await expect(main(page)).toContainText('Autre')
    await expect(main(page)).not.toContainText('n’est plus dans la liste')
    await act(page, 'openLists')
    await expect(names(page)).toHaveText(['Suisse'])
  })
})

test('another device that shows it again meanwhile is not undone', async ({ page }) => {
  await withVault(page, async () => {
    await openGroup(page, 'Belgique')
    await eye(page, 'Fictive Une').click()
    await expect(told(page)).toContainText('Chaîne masquée')
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'channel/s0/0', isIn: false }])
    await act(page, 'openLists')
    await expect(names(page)).toHaveText(['Fictive Une', 'Fictive Deux', 'Fictive Trois'])
    await undo(page).click()
    await expect(told(page)).toContainText('Rien n’a été annulé')
    await expect(names(page)).toHaveText(['Fictive Une', 'Fictive Deux', 'Fictive Trois'])
  })
})

test('everything that was hidden is there, without what is adult nor any identifier', async ({ page }) => {
  await withVault(page, async (address) => {
    const given = { 'channel_meta/s0/late': 'XXX Fictive', 'channel_meta/s0/lost': 'Fictive Perdue', 'movie_category_meta/s0/drama': 'Drames', 'movie_category_meta/s0/late': 'Adultes' }
    await act(page, 'write', Object.entries(given).map(([record, value]) => ({ record, field: 'delivered_name', value })))
    await hide(page, ['series_category/s0/7', 'movie_category/s0/drama', 'movie_category/s0/late', 'theme/sport', 'country/', 'country_theme/BE/news', 'group/away/9', 'channel/s0/late', 'channel/s0/lost', 'channel/away/8', 'channel/s0/1'])
    await openAt(page, address + screens.hidden)
    await expect(title(page)).toHaveText('Liste')
    expect(new URL(page.url()).hash).toBe('#/list')
    await expect.poll(async () => (await about(page)).map(([name, its]) => [name, its!.replace(' · 15:00', '')])).toEqual([
      ['Fictive Deux', 'Avec Belgique · Infos'],
      ['Chaîne sans nom', 'Chaîne'],
      ['Chaîne sans nom', 'Plus chez son fournisseur'],
      ['Nom inconnu', 'Groupe'],
      ['Belgique · Infos', 'Groupe · 2 chaînes'],
      ['Pays inconnu', 'Pays'],
      ['Sport', 'Thème · 2 chaînes'],
      ['Drames', 'Films'],
      ['Nom inconnu', 'Séries'],
    ])
    await expectAccessible(page, 'all that is hidden')
    await eye(page, 'Drames').click()
    await expect(told(page)).toContainText('Réaffiché : Drames')
    await expect(lines(page)).toHaveCount(8)
    // With the keyboard: what is shown again leaves its place to the next one.
    await eye(page, 'Sport').focus()
    await page.keyboard.press('Enter')
    await expect(lines(page)).toHaveCount(7)
    expect(await focused(page)).toMatchObject({ isSeen: true })
    await expect(main(page).locator('.eye:focus')).toHaveCount(1)

    for (const language of languages) {
      await choose(page, 'language', language)
      await openAt(page, address + screens.hidden)
      await expect(lines(page)).toHaveCount(7)
      await expectToFit(page, `what is hidden, ${language}`)
      await thumb(page).nth(2).click()
      await expectToFit(page, `the order of what is hidden, ${language}`)
      await page.keyboard.press('Escape')
    }
  })
})

test('the menus, Manage and a link that was kept lead there, and the arrow back', async ({ page }) => {
  await withVault(page, async (address) => {
    await openGroup(page, 'Belgique')
    await openLine(page, 'Fictive Une')
    await sheet(page).getByRole('button', { name: 'Masquer…' }).click()
    await sheet(page).getByRole('button', { name: 'Masquer Fictive Une' }).click()
    await expect(names(page)).toHaveText(['Fictive Deux', 'Fictive Trois'])
    await openLine(page, 'Fictive Deux')
    await sheet(page).getByRole('link', { name: 'Éléments masqués…' }).click()
    await expect(names(page)).toHaveText(['Fictive Une'])
    await eye(page, 'Fictive Une').click()
    await expect(main(page)).toContainText('Rien n’est masqué.')
    await page.getByRole('link', { name: 'Retour' }).click()
    await expect(names(page)).toHaveText(['Fictive Une', 'Fictive Deux', 'Fictive Trois'])
    expect(new URL(page.url()).hash).toBe('#/list/country/BE')

    await hide(page, ['channel/s0/1'])
    await nav(page, 'Gérer').click()
    await page.getByRole('link', { name: 'Éléments masqués' }).click()
    await expect(names(page)).toHaveText(['Fictive Deux'])
    await page.getByRole('link', { name: 'Retour' }).click()
    await expect(title(page)).toHaveText('Gérer')
    await nav(page, 'Recherche').click()
    await page.getByRole('searchbox').fill('elements masques')
    await page.locator('.found a').click()
    await expect(names(page)).toHaveText(['Fictive Deux'])
    await page.reload()
    await openPage(page, address + '#/list')
  })
})

test('a child sees what it hid, not what a group takes away from it, and shows nothing again', async ({ page }) => {
  await withVault(page, async (address) => {
    await beChild(page)
    await hide(page, ['channel/s0/0', 'country/FR', 'movie_category/s0/drama'])
    await openAt(page, address + screens.hidden)
    await expect(names(page)).toHaveText(['France', 'Fictive Une'])
    await expect(main(page)).toContainText('donnez un code PIN')
    await expect(page.locator('.eye')).toHaveCount(0)
    await show(page, 'Toutes')
    await expect.poll(() => titles(page)).toEqual(['Belgique', 'Pays-Bas'])
    await openGroup(page, 'Belgique')
    await eye(page, 'Fictive Deux').click()
    await expect(told(page)).toContainText('Chaîne masquée : Fictive Deux')
    await expect(undo(page)).toHaveCount(0)
    await openLine(page, 'Fictive Une')
    await expect(sheet(page)).toHaveCount(0)
  })
})

test('all of it is hidden, nothing is, or the site is of no vault: it says so', async ({ page }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openAt(page, address + screens.hidden)
    await expect(main(page)).toContainText('Ce site n’est pas encore relié à votre TV')
    await act(page, 'join', { wrote: { tv: 1 }, sources: [house] })
    await act(page, 'openLists')
    await nav(page, 'Liste').click()
    await expect(groups(page)).toHaveCount(3)
    await openAt(page, address + screens.hidden)
    await expect(main(page)).toContainText('Rien n’est masqué.')
    await expectAccessible(page, 'nothing hidden')
    await hide(page, ['country/BE', 'country/FR', 'country/NL'])
    await openAt(page, address + screens.list)
    await expect(main(page)).toContainText('Tout est masqué ici.')
    await flip(page).click()
    await expect(names(page)).toHaveText(['Pays-Bas', 'France', 'Belgique'])
    // From where its icon leads already, as well.
    await nav(page, 'Liste').click()
    await expect(thumb(page).first()).toHaveText('Affichées')
  })
})

test.describe('with the room for both', () => {
  test.use({ viewport: { width: 1280, height: 800 } })
  test('the three ways to look at it are beside the groups', async ({ page }) => {
    await withVault(page, async () => {
      const filter = (name: string) => page.getByRole('group', { name: 'Montrer' }).getByRole('button', { name })
      await hide(page, ['channel/s0/1', 'country/FR'])
      await expect(filter('Masquées')).toHaveText('Masquées4')
      await filter('Masquées').click()
      await expect(filter('Masquées')).toHaveAttribute('aria-pressed', 'true')
      await expect(names(page)).toHaveText(['France', 'Fictive Deux'])
      await group(page, 'France').getByRole('link').click()
      await expect(names(page)).toHaveText(['Française Une', 'Française Deux', 'Française Sport'])
      await page.getByRole('button', { name: 'Tous les groupes' }).click()
      await expect(names(page)).toHaveText(['France', 'Fictive Deux'])
      await expectAccessible(page, 'what is hidden, beside the groups')
      await filter('Toutes').click()
      await expect(names(page)).toHaveText(['Fictive Une', 'Fictive Deux', 'Fictive Trois'])
      // One that is found tells why it does not show.
      await page.locator('.find input').fill('fran')
      await expect.poll(async () => (await about(page))[0]).toEqual(['Française Une', 'Masquée avec France · Infos'])
    })
  })
})

for (const [size, viewport] of [['phone', { width: 360, height: 780 }], ['computer', { width: 1280, height: 800 }]] as const) {
  for (const theme of ['dark', 'light'] as const) {
    test.describe(`${size}, ${theme}`, () => {
      test.use({ viewport })
      test('what is hidden looks as validated', async ({ page }) => {
        await withVault(page, async (address) => {
          await choose(page, 'theme', theme)
          await hide(page, ['theme/sport', 'channel/s0/gone', 'country/FR', 'channel/s0/1'])
          await openAt(page, address + screens.hidden)
          await expect(lines(page)).toHaveCount(4)
          await page.evaluate(() => document.fonts.ready)
          await expect(page).toHaveScreenshot(`hidden-${theme}-${size}.png`)
          await expectAccessible(page, theme)
        })
      })
    })
  }
}

test('50 000 channels, half of them hidden, are looked at without a freeze', async ({ page }) => {
  test.setTimeout(300_000)
  const channels = Array.from({ length: 50_000 }, (_, nth) => at(`Fictive ${nth + 1}`, ['BE', 'FR', 'NL', 'DE'][nth % 4]!))
  await withVault(
    page,
    async () => {
      await page.evaluate(() => {
        const all = ((window as never as { long: number[] }).long = [] as number[])
        new PerformanceObserver((list) => all.push(...list.getEntries().map(({ duration }) => duration))).observe({ entryTypes: ['longtask'] })
      })
      /** How long the page did not answer, at most, since this was asked last. */
      const frozen = () => page.evaluate(() => Math.max(0, ...(window as never as { long: number[] }).long.splice(0)))
      await hide(page, ['country/FR', 'country/DE'])
      // What is hidden is read before it is asked for, in between.
      await expect(flip(page)).toContainText('25')
      expect(await frozen()).toBeLessThan(1_500)
      const from = Date.now()
      await flip(page).click()
      await expect(names(page)).toHaveText(['Allemagne', 'France'])
      expect(Date.now() - from).toBeLessThan(1_000)
      expect(await frozen()).toBeLessThan(300)
      await expect(thumb(page).first()).toContainText('25')
    },
    channels,
  )
})
