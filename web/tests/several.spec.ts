import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, screens, test } from './checks.ts'
import { bar, does, group, groups, line, lines, names, openGroup, openLine, sheet, thumb, tick, titles, told, toGroups, undo } from './list/in-page.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const at = (name: string, country: string, theme = 'news') => ({ name, country, theme })
const house = { name: 'Maison', isPublished: true, channels: [...['Une', 'Deux', 'Trois', 'Quatre', 'Cinq', 'Six'].map((name) => at(name, 'BE')), at('Sept', 'FR'), at('Huit', 'FR'), at('Neuf', 'FR', 'sport')] }
const nav = (page: Page, name: string) => page.getByRole('navigation').getByRole('link', { name })
const box = (page: Page, name: string) => line(page, name).getByRole('checkbox')
const count = (page: Page) => bar(page).getByRole('status')
const between = (page: Page) => bar(page).getByRole('button', { name: /^Tout entre/ })
const actions = (page: Page) => bar(page).locator('.does button').allTextContents()
const show = async (page: Page, name: string) => {
  await thumb(page).first().click()
  await sheet(page).getByRole('button', { name, exact: true }).click()
}
const answer = (page: Page, name: string | RegExp) => sheet(page).getByRole('button', { name }).click()
const type = async (page: Page, typed: string) => {
  await page.getByRole('textbox').fill(typed)
  await page.keyboard.press('Enter')
}
const hide = async (page: Page, ...items: string[]) => {
  for (const element of items) await act(page, 'write', [{ record: 'hidden/viewer', element, isIn: true }])
  await act(page, 'openLists')
}

/** As a first visit would: what was written since is read. */
const openAt = async (page: Page, address: string) => {
  await page.goto('about:blank')
  await openPage(page, address)
}
/** What the devices are to show, as this browser wrote it. */
const onTv = async (page: Page) => {
  const { groups, channels, playlists } = await act(page, 'shown', 'viewer')
  return { belgium: groups['country']!.find(({ id }) => id === 'country/BE')?.channels.map((id) => channels[id]!.name) ?? [], playlists: playlists.map(({ name, channels }) => [name, channels.map(({ name }) => name)] as const) }
}

const withVault = (page: Page, use: (address: string) => Promise<void>, channels = house.channels) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.list)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [{ ...house, channels }] })
    await act(page, 'openLists')
    await expect(groups(page).first()).toBeVisible()
    await use(address)
  })

test('all that is between two that are ticked is ticked at once, by a button or with Shift', async ({ page }) => {
  await withVault(page, async () => {
    await openGroup(page, 'Belgique')
    await tick(page, 'Deux')
    await expect(between(page)).toHaveCount(0)
    await tick(page, 'Cinq')
    await expect(between(page)).toHaveText('Tout entre (+2)')
    await expectAccessible(page, 'two are ticked')
    await between(page).click()
    await expect(count(page)).toHaveText('4 chaînes cochées')
    await expect(between(page)).toHaveCount(0)
    await expect(box(page, 'Cinq')).toBeFocused()
    // From the last one that was, which ever part of the line is clicked.
    await line(page, 'Six').locator('.open').click({ modifiers: ['Shift'] })
    await expect(count(page)).toHaveText('5 chaînes cochées')
    await bar(page).getByRole('button', { name: 'Tout décocher' }).click()
    await box(page, 'Quatre').click()
    await box(page, 'Une').click({ modifiers: ['Shift'] })
    await expect(count(page)).toHaveText('4 chaînes cochées')
    expect(await page.evaluate(() => getSelection()!.toString())).toBe('')
    // Next to each other, nothing is between.
    await bar(page).getByRole('button', { name: 'Tout décocher' }).click()
    await tick(page, 'Une')
    await tick(page, 'Deux')
    await expect(between(page)).toHaveCount(0)
    // One that is unticked is no end of it.
    await tick(page, 'Cinq')
    await tick(page, 'Cinq')
    await expect(between(page)).toHaveCount(0)
  })
})

test('what shows and what does not are ticked together, each button being for those it is of', async ({ page }) => {
  await withVault(page, async () => {
    await hide(page, 'channel/s0/1', 'country/FR')
    await show(page, 'Toutes')
    await openGroup(page, 'Belgique')
    await tick(page, 'Une')
    expect(await actions(page)).toEqual(['Masquer', 'Déplacer', 'Playlist', 'Favori'])
    await tick(page, 'Deux')
    expect(await actions(page)).toEqual(['Masquer', 'Réafficher', 'Déplacer', 'Playlist', 'Favori'])
    await tick(page, 'Une')
    expect(await actions(page)).toEqual(['Réafficher', 'Déplacer', 'Playlist', 'Favori'])
    await tick(page, 'Une')
    await toGroups(page)
    await openGroup(page, 'France')
    await tick(page, 'Huit')
    await expect(count(page)).toHaveText('3 chaînes cochées')
    await does(page, 'Réafficher').click()
    await expect(told(page)).toContainText('2 chaînes réaffichées')
    // The others of the country stay hidden.
    expect((await act(page, 'hiddenItems')).sort()).toEqual(['channel/s0/6', 'country_theme/FR/sport'])
    await undo(page).click()
    await expect(count(page)).toHaveText('3 chaînes cochées')
    expect((await act(page, 'hiddenItems')).sort()).toEqual(['channel/s0/1', 'country/FR'])
    await does(page, 'Masquer').click()
    await expect(told(page)).toContainText('1 chaîne masquée')
    expect((await act(page, 'hiddenItems')).sort()).toEqual(['channel/s0/0', 'channel/s0/1', 'country/FR'])
  })
})

test('what a country hides and the user put among the favourites can be hidden from there, or shown again with it', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'write', [{ record: 'favorites/viewer', element: 'channel/s0/6', isIn: true }, { record: 'favorites/viewer', element: 'channel/s0/0', isIn: true }])
    await hide(page, 'country/FR')
    await openGroup(page, 'Favoris')
    await tick(page, 'Sept')
    expect(await actions(page)).toEqual(['Masquer', 'Réafficher', 'Déplacer', 'Playlist', 'Plus favori'])
    await does(page, 'Masquer').click()
    await expect(told(page)).toContainText('1 chaîne masquée')
    await expect(names(page)).toHaveText(['Une'])
    await undo(page).click()
    await expect(names(page)).toHaveText(['Sept', 'Une'])
    await does(page, 'Réafficher').click()
    await expect(told(page)).toContainText('1 chaîne réaffichée')
    expect((await act(page, 'hiddenItems')).sort()).toEqual(['channel/s0/7', 'country_theme/FR/sport'])
    await undo(page).click()
    await bar(page).getByRole('button', { name: 'Tout décocher' }).click()

    // It shows here, and does not in its country.
    await show(page, 'Toutes')
    await expect(line(page, 'Sept').locator('.eye')).toHaveAccessibleName('Masquer Sept')
    await toGroups(page)
    await show(page, 'Toutes')
    await openGroup(page, 'France')
    await expect(line(page, 'Sept').locator('.eye')).toHaveAccessibleName('Réafficher Sept')
    // A child has it as well, and may hide it.
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await act(page, 'openLists')
    await toGroups(page)
    await expect(group(page, 'Belgique')).toBeVisible()
    await openGroup(page, 'Favoris')
    await expect(names(page)).toHaveText(['Sept', 'Une'])
    await line(page, 'Sept').locator('.eye').click()
    await expect(told(page)).toContainText('Chaîne masquée : Sept')
    await expect(names(page)).toHaveText(['Sept', 'Une'].slice(1))
  })
})

test('a group that is ticked by its box is hidden as a group, with what will come there, and its channels one by one once some are not', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'write', [{ record: 'favorites/viewer', element: 'channel/s0/6', isIn: true }])
    await act(page, 'openLists')
    const boxOf = (name: string) => group(page, name).getByRole('checkbox')
    await boxOf('France').click()
    await openGroup(page, 'Belgique')
    await tick(page, 'Une')
    await tick(page, 'Deux')
    await expect(count(page)).toHaveText('5 chaînes cochées')
    await does(page, 'Masquer').click()
    await expect(told(page)).toContainText('1 pays et 2 chaînes masqués')
    expect((await act(page, 'hiddenItems')).sort()).toEqual(['channel/s0/0', 'channel/s0/1', 'country/FR'])
    await toGroups(page)
    // It is where the user put it all the same.
    expect(await titles(page)).toEqual(['Favoris', 'Belgique'])
    await undo(page).click()
    await expect(count(page)).toHaveText('5 chaînes cochées')
    expect(await act(page, 'hiddenItems')).toEqual([])
    // The same as it was, once taken back.
    await does(page, 'Masquer').click()
    await expect(told(page)).toContainText('1 pays et 2 chaînes masqués')
    await undo(page).click()
    await openGroup(page, 'France')
    await tick(page, 'Huit')
    await tick(page, 'Huit')
    await does(page, 'Masquer').click()
    await expect(told(page)).toContainText('5 chaînes masquées')
    expect(await act(page, 'hiddenItems')).not.toContain('country/FR')
    await undo(page).click()
    await bar(page).getByRole('button', { name: 'Tout décocher' }).click()
    await expect(told(page)).toHaveText('', { timeout: 15_000 })

    // The other way around as well.
    await toGroups(page)
    await group(page, 'France').locator('.eye').click()
    await thumb(page).nth(1).click()
    await thumb(page).nth(2).click()
    await answer(page, 'Par groupe')
    await boxOf('France').click()
    await does(page, 'Réafficher').click()
    await expect(told(page)).toContainText('3 chaînes réaffichées')
    expect(await act(page, 'hiddenItems')).toEqual([])
  })
})

test('a group whose channels left the list is not ticked as a group any more, whatever comes back', async ({ page }) => {
  await withVault(page, async () => {
    const tickBoth = async () => {
      await group(page, 'France').getByRole('checkbox').click()
      await openGroup(page, 'Belgique')
      await tick(page, 'Une')
      await toGroups(page)
      await group(page, 'France').locator('.eye').click()
      await expect(count(page)).toHaveText('1 chaîne cochée')
    }
    await tickBoth()
    await undo(page).click()
    await expect(group(page, 'France')).toHaveCount(1)
    await expect(count(page)).toHaveText('1 chaîne cochée')
    await does(page, 'Masquer').click()
    await expect(told(page)).toContainText('1 chaîne masquée')
    expect(await act(page, 'hiddenItems')).toEqual(['channel/s0/0'])
    await undo(page).click()
    await bar(page).getByRole('button', { name: 'Tout décocher' }).click()

    await hide(page, 'channel/s0/1')
    await tickBoth()
    await openGroup(page, 'Belgique')
    await tick(page, 'Une')
    await show(page, 'Toutes')
    await tick(page, 'Deux')
    await does(page, 'Réafficher').click()
    await expect(told(page)).toContainText('1 chaîne réaffichée')
    expect(await act(page, 'hiddenItems')).toEqual(['country/FR'])
  })
})

test('what was hidden is ticked where it is told, and a tick is not kept on what left the list', async ({ page }) => {
  await withVault(page, async () => {
    await hide(page, 'channel/s0/1', 'channel/s0/2')
    await thumb(page).nth(1).click()
    await page.locator('.cap label').click()
    await expect(count(page)).toHaveText('2 chaînes cochées')
    await act(page, 'write', [{ record: 'hidden/viewer', element: 'channel/s0/1', isIn: false }])
    await act(page, 'openLists')
    await expect(names(page)).toHaveText(['Trois'])
    // It shows again: it is still what was ticked.
    await expect(count(page)).toHaveText('2 chaînes cochées')
    expect(await actions(page)).toContain('Masquer')
    await does(page, 'Réafficher').click()
    await expect(told(page)).toContainText('1 chaîne réaffichée')
    await nav(page, 'Liste').click()
    await openGroup(page, 'Belgique')
    await tick(page, 'Une')
    await tick(page, 'Deux')
    await line(page, 'Une').locator('.eye').click()
    await expect(told(page)).toContainText('Chaîne masquée')
    await expect(count(page)).toHaveText('1 chaîne cochée')
  })
})

test('several go into a playlist at once, those that are there already being left as they are', async ({ page }) => {
  await withVault(page, async () => {
    await openGroup(page, 'Belgique')
    await tick(page, 'Trois')
    await tick(page, 'Une')
    await does(page, 'Playlist').click()
    await expect(sheet(page)).toHaveAccessibleName('2 chaînes')
    await answer(page, 'Nouvelle playlist')
    await type(page, 'Soir')
    await expect(told(page)).toContainText('Playlist « Soir » créée avec 2 chaînes')
    await tick(page, 'Trois')
    await tick(page, 'Quatre')
    await does(page, 'Playlist').click()
    await answer(page, 'Soir')
    await expect(told(page)).toContainText('1 chaîne ajoutée à « Soir »')
    const inIt = async () => (await onTv(page)).playlists
    expect(await inIt()).toEqual([['Soir', ['Une', 'Trois', 'Quatre']]])
    await undo(page).click()
    await expect(told(page)).toHaveText('Annulé')
    expect(await inIt()).toEqual([['Soir', ['Une', 'Trois']]])
    await expect(count(page)).toHaveText('2 chaînes cochées')
    await tick(page, 'Quatre')
    await does(page, 'Playlist').click()
    await expect(sheet(page).getByRole('button', { name: 'Soir' })).toHaveAttribute('aria-disabled', 'true')
  })
})

test('several go before a channel that is touched, or after it, in the group they are seen in', async ({ page }) => {
  await withVault(page, async () => {
    await openGroup(page, 'Belgique')
    await tick(page, 'Cinq')
    await tick(page, 'Trois')
    await does(page, 'Déplacer').click()
    await answer(page, 'Avant une chaîne…')
    const pick = page.locator('.pick')
    await expect(pick).toContainText('Touchez la chaîne avant laquelle placer : 2 chaînes')
    await expectAccessible(page, 'where to put them')
    await expect(line(page, 'Trois').getByRole('button')).toHaveAttribute('aria-disabled', 'true')
    await line(page, 'Trois').getByRole('button').click({ force: true })
    await line(page, 'Une').getByRole('button').click()
    await expect(told(page)).toContainText('2 chaînes placées avant « Une »')
    await expect(names(page)).toHaveText(['Trois', 'Cinq', 'Une', 'Deux', 'Quatre', 'Six'])
    await undo(page).click()
    await expect(names(page)).toHaveText(['Une', 'Deux', 'Trois', 'Quatre', 'Cinq', 'Six'])
    await expect(count(page)).toHaveText('2 chaînes cochées')
    // From one alone, by its menu, and looked for by its name.
    await bar(page).getByRole('button', { name: 'Tout décocher' }).click()
    await openLine(page, 'Une')
    await answer(page, 'Déplacer dans la liste')
    await answer(page, 'Après une chaîne…')
    await expect(pick).toContainText('Touchez la chaîne après laquelle placer : Une')
    await page.getByRole('searchbox').fill('cin')
    await expect(names(page)).toHaveText(['Cinq'])
    await line(page, 'Cinq').getByRole('button').click()
    await expect(told(page)).toContainText('1 chaîne placée après « Cinq »')
    await expect(names(page)).toHaveText(['Deux', 'Trois', 'Quatre', 'Cinq', 'Une', 'Six'])
  })
})

test('looking for the place is left without anything being moved, and the order is that of the TV again after a move', async ({ page }) => {
  await withVault(page, async () => {
    await openGroup(page, 'Belgique')
    await thumb(page).nth(2).click()
    await answer(page, 'De A à Z')
    await expect(names(page).first()).toHaveText('Cinq')
    await tick(page, 'Une')
    await does(page, 'Déplacer').click()
    await answer(page, 'Après une chaîne…')
    // Its place is one of the TV.
    await expect(names(page)).toHaveText(['Une', 'Deux', 'Trois', 'Quatre', 'Cinq', 'Six'])
    await page.getByRole('button', { name: 'Abandonner' }).click()
    await expect(names(page).first()).toHaveText('Cinq')
    await expect(count(page)).toHaveText('1 chaîne cochée')
    await does(page, 'Déplacer').click()
    await answer(page, 'Après une chaîne…')
    await page.keyboard.press('Escape')
    await expect(page.locator('.pick')).toHaveCount(0)
    await does(page, 'Déplacer').click()
    await answer(page, 'Après une chaîne…')
    await line(page, 'Deux').getByRole('button').click()
    await expect(names(page)).toHaveText(['Deux', 'Une', 'Trois', 'Quatre', 'Cinq', 'Six'])
    // Those of two groups have no place in common.
    await tick(page, 'Une')
    await toGroups(page)
    await openGroup(page, 'France')
    await tick(page, 'Sept')
    await does(page, 'Déplacer').click()
    await expect(sheet(page).getByRole('button', { name: 'Avant une chaîne…' })).toHaveAttribute('aria-disabled', 'true')
    await expect(sheet(page)).toContainText('Un seul groupe à la fois')
  })
})

test('what is hidden is moved too, and is there once it shows again', async ({ page }) => {
  await withVault(page, async () => {
    await hide(page, 'channel/s0/4')
    await show(page, 'Toutes')
    await openGroup(page, 'Belgique')
    await tick(page, 'Cinq')
    await tick(page, 'Six')
    await does(page, 'Déplacer').click()
    await answer(page, 'Avant une chaîne…')
    await line(page, 'Deux').getByRole('button').click()
    await expect(told(page)).toContainText('2 chaînes placées avant « Deux »')
    await expect(names(page)).toHaveText(['Une', 'Cinq', 'Six', 'Deux', 'Trois', 'Quatre'])
    await tick(page, 'Cinq')
    await does(page, 'Déplacer').click()
    await answer(page, 'En tête')
    await expect(names(page)).toHaveText(['Cinq', 'Une', 'Six', 'Deux', 'Trois', 'Quatre'])
  })
})

test('a playlist is filled from its own menu, and left as it is when that is given up', async ({ page }) => {
  await withVault(page, async () => {
    await openGroup(page, 'Belgique')
    await tick(page, 'Une')
    await does(page, 'Playlist').click()
    await answer(page, 'Nouvelle playlist')
    await type(page, 'Soir')
    const fill = async () => {
      await page.getByRole('button', { name: 'Actions sur Soir' }).click()
      await answer(page, 'Ajouter des chaînes…')
    }
    await nav(page, 'Gérer').click()
    await page.getByRole('main').getByRole('link', { name: 'Playlists' }).click()
    await fill()
    const filling = page.locator('.pick')
    await expect(filling).toContainText('Cochez les chaînes à ajouter à « Soir »')
    await expectAccessible(page, 'a playlist is filled')
    await openGroup(page, 'Belgique')
    await tick(page, 'Une')
    await expect(bar(page).locator('.does button')).toHaveAttribute('aria-disabled', 'true')
    await tick(page, 'Deux')
    await toGroups(page)
    await openGroup(page, 'France')
    await tick(page, 'Huit')
    expect(await actions(page)).toEqual(['Ajouter à « Soir »'])
    await bar(page).locator('.does button').click()
    await expect(told(page)).toContainText('2 chaînes ajoutées à « Soir »')
    await expect(filling).toHaveCount(0)
    await toGroups(page)
    await page.getByRole('link', { name: 'Retour' }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Playlists')
    await expect(page.locator('.channels li b')).toHaveText(['1 · Une', '2 · Deux', '3 · Huit'])
    await fill()
    await filling.getByRole('button', { name: 'Abandonner' }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Playlists')
    // It is over once the list is left.
    await fill()
    await nav(page, 'Accueil').click()
    await nav(page, 'Liste').click()
    await expect(groups(page).first()).toBeVisible()
    await expect(filling).toHaveCount(0)
  })
})

test('a playlist, a channel or a group that goes away before the last touch changes nothing, and it is said', async ({ page }) => {
  await withVault(page, async () => {
    await openGroup(page, 'Belgique')
    await tick(page, 'Une')
    await does(page, 'Playlist').click()
    await answer(page, 'Nouvelle playlist')
    await type(page, 'Soir')
    await expect(told(page)).toContainText('Soir')
    const playlist = await act(page, 'playlistNamed', 'Soir')
    await tick(page, 'Deux')
    await does(page, 'Playlist').click()
    // Deleted elsewhere while it is about to be chosen: the page does not know yet.
    await act(page, 'write', [{ record: playlist, field: 'name', value: null }])
    await answer(page, 'Soir')
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    await expect(count(page)).toHaveText('1 chaîne cochée')
    // The place was about to be touched when it went away.
    await does(page, 'Déplacer').click()
    await answer(page, 'Avant une chaîne…')
    await hide(page, 'country/BE')
    await expect(page.locator('.pick')).toHaveCount(0)
  })
})

test('500 channels are hidden, shown again, moved and put in a playlist in one gesture each, and taken back whole', async ({ page }) => {
  test.setTimeout(120_000)
  const many = Array.from({ length: 501 }, (_, index) => at(`Longue Chaîne Fictive Numéro ${index}`, 'BE'))
  await withVault(
    page,
    async () => {
      await openGroup(page, 'Belgique')
      await lines(page).nth(1).getByRole('checkbox').click()
      await page.getByRole('main').evaluate((main) => (main.scrollTop = main.scrollHeight))
      await line(page, many[500]!.name).getByRole('checkbox').click({ modifiers: ['Shift'] })
      await expect(count(page)).toHaveText('500 chaînes cochées')
      const inOrder = async () => (await onTv(page)).belgium
      const all = await inOrder()
      expect(all).toHaveLength(501)
      const back = async () => {
        await undo(page).click()
        await expect(told(page)).toHaveText('Annulé', { timeout: 20_000 })
        await expect(count(page)).toHaveText('500 chaînes cochées')
        expect(await inOrder()).toEqual(all)
        expect(await act(page, 'hiddenItems')).toEqual([])
      }
      await does(page, 'Masquer').click()
      await expect(told(page)).toContainText('500 chaînes masquées', { timeout: 20_000 })
      expect(await inOrder()).toHaveLength(1)
      await back()
      await does(page, 'Déplacer').click()
      await answer(page, 'En tête')
      await expect(told(page)).toContainText('500 chaînes en tête', { timeout: 20_000 })
      expect((await inOrder()).at(-1)).toBe(all[0])
      await back()
      await does(page, 'Playlist').click()
      await answer(page, 'Nouvelle playlist')
      await type(page, 'Tout')
      await expect(told(page)).toContainText('créée avec 500 chaînes', { timeout: 20_000 })
      expect((await onTv(page)).playlists[0]![1]).toHaveLength(500)
      await undo(page).click()
      await expect(told(page)).toHaveText('Annulé', { timeout: 20_000 })
      expect((await onTv(page)).playlists).toEqual([])
    },
    many,
  )
})

test('a child ticks what it sees alone, and has no playlist to fill', async ({ page }) => {
  await withVault(page, async () => {
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await hide(page, 'channel/s0/1')
    await show(page, 'Toutes')
    await openGroup(page, 'Belgique')
    await expect(box(page, 'Deux')).toHaveCount(0)
    await page.locator('.cap label').click()
    await expect(count(page)).toHaveText('5 chaînes cochées')
    expect(await actions(page)).toEqual(['Masquer', 'Déplacer', 'Favori'])
  })
})

for (const theme of ['dark', 'light']) {
  for (const [size, width, height] of [['phone', 360, 740], ['computer', 1280, 800]] as const) {
    test.describe(size, () => {
      test.use({ viewport: { width, height } })
      test(`several looked at together, ${theme}`, async ({ page }) => {
        await withVault(page, async (address) => {
          await hide(page, 'channel/s0/1', 'channel/s0/3')
          await choose(page, 'theme', theme)
          await openAt(page, address + screens.list)
          if (size === 'phone') await show(page, 'Toutes')
          else await page.getByRole('group', { name: 'Montrer' }).getByRole('button', { name: 'Toutes' }).click()
          await openGroup(page, 'Belgique')
          await tick(page, 'Une')
          await tick(page, 'Quatre')
          await page.mouse.move(0, 0)
          await expect(page).toHaveScreenshot(`several-${theme}-${size}.png`)
          await does(page, 'Déplacer').click()
          await answer(page, 'Après une chaîne…')
          await page.mouse.move(0, 0)
          await expect(page).toHaveScreenshot(`place-${theme}-${size}.png`)
        })
      })
    })
  }
}

test('all that is done of several fits a phone in every language', async ({ page }) => {
  test.setTimeout(150_000)
  await withVault(page, async (address) => {
    await openGroup(page, 'Belgique')
    await tick(page, 'Une')
    await does(page, 'Playlist').click()
    await answer(page, 'Nouvelle playlist')
    await type(page, 'Soir')
    await hide(page, 'channel/s0/1')
    for (const language of languages) {
      await choose(page, 'language', language)
      await openAt(page, address + screens.list)
      await thumb(page).first().click()
      await sheet(page).locator('.menu button').nth(2).click()
      await groups(page).first().getByRole('link').click()
      await tick(page, 'Deux')
      await tick(page, 'Cinq')
      await expect(bar(page).locator('.does button')).toHaveCount(5)
      await expectToFit(page, `${language}, five actions`)
      await expectAccessible(page, `${language}, five actions`)
      await bar(page).locator('.does button').nth(3).click()
      await expectToFit(page, `${language}, which playlist`)
      await page.keyboard.press('Escape')
      await bar(page).locator('.does button').nth(2).click()
      await expectToFit(page, `${language}, where to`)
      await sheet(page).locator('.menu button').nth(2).click()
      await expectToFit(page, `${language}, before which`)
      await expectAccessible(page, `${language}, before which`)
      await page.keyboard.press('Escape')
    }
  })
})
