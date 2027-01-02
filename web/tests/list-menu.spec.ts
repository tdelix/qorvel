import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { entries, group, groups, line, lines, names, openGroup, openLine, openMenu, pick, sheet, title, titles, told, toGroups, undo } from './list/in-page.ts'
import type { Actions } from './list/page.tsx'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
const withList = (page: Page, use: () => Promise<void>) =>
  withBuiltPage(page, 'tests/list', async (address) => {
    await openPage(page, address + screens.list)
    await act(page, 'small')
    await act(page, 'show')
    await use()
  })
const button = (page: Page, name: string) => line(page, name).locator('.open')
const does = async (page: Page, name: string, entry: string) => {
  await openLine(page, name)
  await pick(page, entry)
}

test('a channel and a group each have a menu, in the words of the TV', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'Favoris')
    await openLine(page, 'Beta Info')
    await expect(sheet(page)).toHaveAccessibleName('Beta Info')
    expect(await entries(page)).toEqual(['Retirer des favoris', 'Ajouter à une playlist…', 'Ajouter à « Evening »', 'Nouveau groupe avec cette chaîne', 'Renommer', 'Déplacer dans la liste', 'Masquer…'])
    await sheet(page).getByRole('button', { name: 'Masquer…' }).click()
    expect(await entries(page)).toEqual(['Masquer Beta Info', 'Masquer le thème « Infos »'])
    await expect(sheet(page)).toHaveAccessibleName('Beta Info')
    await sheet(page).getByRole('button', { name: 'Masquer Beta Info' }).click()
    await expect(sheet(page)).toHaveCount(0)
    await toGroups(page)

    await openGroup(page, 'Pays inconnu')
    await openMenu(page)
    expect(await entries(page)).toEqual(['Déplacer dans la liste', 'Masquer le pays « Pays inconnu »', 'Nouveau groupe', 'Nouvelle playlist'])
    await sheet(page).getByRole('button', { name: 'Masquer le pays' }).click()
    await expect(page.getByText('Tout est masqué ici.')).toBeVisible()
    await toGroups(page)

    await openGroup(page, 'Evening')
    await openMenu(page)
    expect(await entries(page)).toEqual(['Renommer', 'Déplacer dans la liste', 'Supprimer « Evening »', 'Nouveau groupe', 'Nouvelle playlist'])
    await sheet(page).getByRole('button', { name: 'Annuler' }).click()
    expect(await act(page, 'chosen')).toEqual([
      ['hideChannel', null, 'favorites', 'channel/main/b'],
      ['hide', 'country/', 'country/', null],
    ])
  })
})

test('a menu is opened, gone through and left with the keyboard, which goes on from where it was', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'Pays inconnu')
    await button(page, 'Epsilon').focus()
    await page.keyboard.press('Enter')
    await expect(sheet(page)).toBeVisible()
    const all = await sheet(page).getByRole('button').count()
    const met = new Set<string>()
    for (let at = 0; at < all; at++) {
      const its = (await focused(page))!
      expect(its.isSeen, `${its.name}`).toBe(true)
      met.add(its.name!)
      await page.keyboard.press('Tab')
    }
    expect(met.size).toBe(all)
    await page.keyboard.press('Escape')
    await expect(sheet(page)).toHaveCount(0)
    await expect(button(page, 'Epsilon')).toBeFocused()
    // A touch beside it leaves it too.
    await openLine(page, 'Epsilon')
    await page.mouse.click(10, 10)
    await expect(sheet(page)).toHaveCount(0)
    expect(await act(page, 'chosen')).toEqual([])
  })
})

test('what may be hidden from a channel is behind one line, which leaving it comes back to', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'Pays inconnu')
    const more = sheet(page).getByRole('button', { name: 'Masquer…' })
    await openLine(page, 'Epsilon')
    await more.focus()
    await page.keyboard.press('Enter')
    await expect(sheet(page).getByRole('button', { name: 'Masquer Epsilon' })).toBeFocused()
    await expect(sheet(page)).toHaveCount(1)
    await page.keyboard.press('Escape')
    await expect(more).toBeFocused()
    await more.click()
    await sheet(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(more).toBeFocused()
    await page.keyboard.press('Escape')
    await expect(sheet(page)).toHaveCount(0)
    await expect(button(page, 'Epsilon')).toBeFocused()
    // Opened again, it starts from its first line.
    await openLine(page, 'Epsilon')
    await expect(sheet(page).locator('.menu button').first()).toBeFocused()
    expect(await act(page, 'chosen')).toEqual([])
  })
})

test('the menu of what goes away meanwhile goes with it, and that of what stays does not', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'Pays inconnu')
    await openLine(page, 'Epsilon')
    await act(page, 'change', 'channel_meta/main/d', { name: 'Renamed elsewhere' })
    await act(page, 'redraw')
    await expect(sheet(page)).toBeVisible()
    await act(page, 'hide', 'country/')
    await act(page, 'redraw')
    await expect(sheet(page)).toHaveCount(0)
  })
})

const hide = { fr: 'Masquer…', en: 'Hide…', nl: 'Verbergen…', de: 'Ausblenden…', es: 'Ocultar…' }
test('the menus fit a phone in every language', async ({ page }) => {
  test.setTimeout(90_000)
  await withList(page, async () => {
    await openGroup(page, 'Favoris')
    for (const language of languages) {
      await act(page, 'show', language)
      await openMenu(page)
      await expectToFit(page, `${language}, a group`)
      await expectAccessible(page, `${language}, a group`)
      await page.keyboard.press('Escape')
      await lines(page).first().locator('.open').click()
      await expectToFit(page, language)
      await expectAccessible(page, language)
      await sheet(page).getByRole('button', { name: hide[language], exact: true }).click()
      await expectToFit(page, `${language}, hiding`)
      await expectAccessible(page, `${language}, hiding`)
      await page.keyboard.press('Escape')
      await page.keyboard.press('Escape')
    }
  })
})

/** Those of a group, looked at from the groups, which are gone back to. */
const namesIn = async (page: Page, name: string) => {
  const count = await group(page, name).locator('small').textContent()
  await openGroup(page, name)
  const all = await names(page).allTextContents()
  expect(`${all.length}`).toBe(count)
  await toGroups(page)
  return all
}

test('a gesture is told, and taken back from there', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'Pays inconnu')
    const star = line(page, 'Epsilon').getByRole('img', { name: 'Favoris' })
    await does(page, 'Epsilon', 'Ajouter aux favoris')
    await expect(told(page)).toContainText('Ajouté aux favoris : Epsilon')
    await expect(star).toBeVisible()
    await expect(button(page, 'Epsilon')).toBeFocused()
    await undo(page).focus()
    await page.keyboard.press('Enter')
    await expect(told(page)).toHaveText('Annulé')
    await expect(star).toHaveCount(0)
    await expect(button(page, 'Epsilon')).toBeFocused()
    expect(await act(page, 'asked')).toEqual([{ does: 'addFavourite' }, { does: 'undo' }])
  })
})

test('the last gesture alone can be taken back, for eight seconds or as long as its button has the focus, on any page of the list', async ({ page }) => {
  await page.clock.install()
  await withList(page, async () => {
    await openGroup(page, 'France')
    await does(page, 'My cartoons', 'Ajouter aux favoris')
    await expect(undo(page)).toBeVisible()
    await page.clock.runFor(5000)
    await does(page, 'My cartoons', 'Masquer My cartoons')
    await expect(told(page)).toContainText('Chaîne masquée')
    await toGroups(page)
    await expect(undo(page)).toHaveCount(1)
    await page.clock.runFor(7000)
    await undo(page).focus()
    await page.clock.runFor(9000)
    await expect(undo(page)).toBeFocused()
    await page.keyboard.press('Shift+Tab')
    await page.clock.runFor(8100)
    await expect(told(page)).toBeEmpty()
  })
})

test('what came of a gesture is not told once another one was made', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await act(page, 'hold')
    await does(page, 'My cartoons', 'Ajouter aux favoris')
    await act(page, 'hold', false)
    await openLine(page, 'Gamma')
    await pick(page, 'Masquer Gamma')
    await expect(told(page)).toContainText('Chaîne masquée')
    await act(page, 'goOn')
    await expect(line(page, 'My cartoons').getByRole('img', { name: 'Favoris' })).toBeVisible()
    await expect(told(page)).toContainText('Chaîne masquée')
  })
})

test('the focus goes on from what is left when a line goes away, and from the title when its group does', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'Belgique')
    await does(page, 'Alpha', 'Masquer Alpha')
    await expect(told(page)).toContainText('Chaîne masquée')
    await expect(button(page, 'Beta Info')).toBeFocused()
    await does(page, 'Beta Info', 'Masquer Beta Info')
    await expect(page.getByText('Tout est masqué ici.')).toBeVisible()
    await expect(title(page)).toBeFocused()
  })
})

test('what cannot be made is said, with nothing to take back', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'Pays inconnu')
    for (const [end, words] of [
      ['gone', 'Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.'],
      ['wrongClock', 'Rien n’a été modifié : la date et l’heure de cet appareil sont fausses.'],
    ] as const) {
      await act(page, 'end', end)
      await does(page, 'Epsilon', 'Ajouter aux favoris')
      await expect(told(page)).toHaveText(words)
    }
    await act(page, 'end', 'made')
    await toGroups(page)
    await openGroup(page, 'Evening')
    await openMenu(page)
    await pick(page, 'Renommer')
    await sheet(page).getByRole('textbox').fill('Night')
    await page.keyboard.press('Enter')
    await expect(told(page)).toContainText('Nouveau nom : Night')
    await expect(title(page)).toHaveText('Night')
    // The group is deleted elsewhere meanwhile.
    await act(page, 'end', 'gone')
    await undo(page).click()
    await expect(told(page)).toHaveText('Rien n’a été annulé : la liste a changé entre-temps.')
  })
})

test.describe('when the browser cannot keep it', () => {
  test.use({ expectedProblem: /A change of the list was not kept/ })
  test('a gesture that could not be taken back can still be, but not one of which nothing is left', async ({ page }) => {
    await withList(page, async () => {
      await openGroup(page, 'Pays inconnu')
      const star = line(page, 'Epsilon').getByRole('img', { name: 'Favoris' })
      await does(page, 'Epsilon', 'Ajouter aux favoris')
      await act(page, 'end', 'failed')
      await undo(page).click()
      await expect(told(page)).toContainText('La modification n’a pas pu être enregistrée.')
      await expect(star).toBeVisible()
      await act(page, 'end', 'made')
      await undo(page).click()
      await expect(told(page)).toHaveText('Annulé')
      await expect(star).toHaveCount(0)

      await does(page, 'Epsilon', 'Ajouter aux favoris')
      await act(page, 'end', 'gone')
      await undo(page).click()
      await expect(told(page)).toHaveText('Rien n’a été annulé : la liste a changé entre-temps.')
    })
  })

  test('it is said', async ({ page }) => {
    await withList(page, async () => {
      await openGroup(page, 'Pays inconnu')
      await act(page, 'end', 'failed')
      await does(page, 'Epsilon', 'Ajouter aux favoris')
      await expect(told(page)).toHaveText('La modification n’a pas pu être enregistrée.')
    })
  })
})

test('a child hides without being able to show it again, and takes back the rest', async ({ page }) => {
  await withList(page, async () => {
    await act(page, 'child')
    await act(page, 'redraw')
    await openGroup(page, 'Pays inconnu')
    await openMenu(page)
    await pick(page, 'Masquer le pays')
    await expect(told(page)).toHaveText('Pays masqué : Pays inconnu')
    await toGroups(page)
    await openGroup(page, 'Favoris')
    await does(page, 'Beta Info', 'Masquer Beta Info')
    await expect(told(page)).toHaveText('Chaîne masquée : Beta Info')
    await toGroups(page)
    await openGroup(page, 'Evening')
    await openMenu(page)
    await pick(page, 'Supprimer')
    await expect(undo(page)).toBeVisible()
  })
})

test('a new group is given a name that is free, or the one that is typed', async ({ page }) => {
  await withList(page, async () => {
    await act(page, 'change', 'personal_group/viewer/other', { name: 'Mon groupe 1', position: 'X' })
    await act(page, 'redraw')
    await openGroup(page, 'Pays inconnu')
    await does(page, 'Epsilon', 'Nouveau groupe avec cette chaîne')
    const field = sheet(page).getByRole('textbox', { name: 'Nom du groupe' })
    await expect(field).toBeFocused()
    await expect(field).toHaveValue('Mon groupe 2')
    // It is there to be replaced.
    await page.keyboard.type('   ')
    await page.keyboard.press('Enter')
    await expect(sheet(page).getByRole('alert')).toHaveText('Écrivez un nom.')
    await expect(field).toBeFocused()
    await page.keyboard.type(`${'n'.repeat(120)}`)
    expect((await field.inputValue()).length).toBe(100)
    await expect(sheet(page).getByRole('alert')).toBeEmpty()
    await field.fill('  Morning ')
    await sheet(page).getByRole('button', { name: 'Enregistrer' }).click()
    await expect(told(page)).toContainText('Groupe créé : Morning')
    await expect(button(page, 'Epsilon')).toBeFocused()
    expect(await act(page, 'asked')).toEqual([{ does: 'newGroup', name: 'Morning' }])
    await toGroups(page)
    expect(await titles(page)).toContain('Morning')
  })
})

test('what is being typed stays as it is, with the finger where it was, whatever is received meanwhile', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'Pays inconnu')
    await does(page, 'Epsilon', 'Nouveau groupe avec cette chaîne')
    const field = sheet(page).getByRole('textbox', { name: 'Nom du groupe' })
    await page.keyboard.type('Mor')
    await act(page, 'change', 'channel_meta/main/d', { name: 'Renamed elsewhere' })
    await act(page, 'redraw')
    // The line whose menu was opened goes away.
    await act(page, 'hide', 'country/')
    await act(page, 'redraw')
    await expect(lines(page)).toHaveCount(0)
    await expect(field).toBeFocused()
    await page.keyboard.type('ning')
    await expect(field).toHaveValue('Morning')
  })
})

test('a name is changed, left as it is, or given back to the provider', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await does(page, 'My cartoons', 'Renommer')
    await expect(sheet(page)).toContainText('Nom donné par le fournisseur : FR: Delta Junior')
    await page.keyboard.press('Enter')
    await expect(sheet(page)).toHaveCount(0)
    expect(await act(page, 'asked')).toEqual([])

    await does(page, 'My cartoons', 'Renommer')
    await page.keyboard.type(' 2')
    await page.keyboard.press('Enter')
    await expect(told(page)).toContainText('Nouveau nom : My cartoons 2')
    await does(page, 'My cartoons 2', 'Renommer')
    await sheet(page).getByRole('button', { name: 'Nom d’origine' }).click()
    await expect(told(page)).toContainText('Nom d’origine')
    await expect(button(page, 'Delta Junior')).toBeFocused()
    await does(page, 'Delta Junior', 'Renommer')
    await expect(sheet(page).getByRole('button', { name: 'Nom d’origine' })).toHaveCount(0)
    expect(await act(page, 'asked')).toEqual([{ does: 'rename', name: 'My cartoons 2' }, { does: 'rename', name: null }])
  })
})

test('a channel goes to an end of its group or into one of the user, from its menu', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await does(page, 'My cartoons', 'Déplacer dans la liste')
    await expect(sheet(page)).toHaveAccessibleName('My cartoons')
    expect(await entries(page)).toEqual(['En têteFrance', 'À la finFrance', 'Avant une chaîne…', 'Après une chaîne…', 'Evening', 'Nouveau groupe…'])
    await pick(page, 'En tête')
    await expect(told(page)).toContainText('1 chaîne en tête de « France »')
    await expect(names(page)).toHaveText(['My cartoons', 'Gamma', 'Gamma'])
    await expect(button(page, 'My cartoons')).toBeFocused()
    await undo(page).click()
    await expect(names(page)).toHaveText(['Gamma', 'Gamma', 'My cartoons'])
    await does(page, 'My cartoons', 'Déplacer dans la liste')
    await pick(page, 'Evening')
    await expect(told(page)).toContainText('1 chaîne ajoutée à « Evening »')
    // Alone in its group, it has nowhere to go in it.
    await toGroups(page)
    await openGroup(page, 'Evening')
    await does(page, 'My cartoons', 'Déplacer dans la liste')
    expect(await entries(page)).toEqual(['En têteC’est tout le groupe', 'À la finC’est tout le groupe', 'Avant une chaîne…', 'Après une chaîne…', 'Retirer du groupe personnel', 'Nouveau groupe…'])
    await expect(sheet(page).getByRole('button', { name: 'En tête' })).toHaveAttribute('aria-disabled', 'true')
    await pick(page, 'Retirer du groupe personnel')
    await expect(told(page)).toContainText('1 chaîne retirée de « Evening »')
    await expect(page.getByText('Aucune chaîne dans ce groupe')).toBeVisible()
  })
})

const arrows = (page: Page) => page.getByRole('group', { name: 'Déplacer dans la liste' })
/** Also a button that does nothing now, which Playwright would wait for. */
const press = (page: Page, name: string) => arrows(page).getByRole('button', { name }).click({ force: true })
const headings = (page: Page) => page.locator('.channels h2').allTextContents()

test('a group is moved with the arrows among those of its kind, and written once, when that is asked', async ({ page }) => {
  await withList(page, async () => {
    const all = await titles(page)
    const [last, before] = [all.at(-1)!, all.at(-2)!]
    const move = async () => {
      await openMenu(page)
      await pick(page, 'Déplacer dans la liste')
    }
    await openGroup(page, last)
    await move()
    await expect(arrows(page).getByRole('button', { name: 'Monter' })).toBeFocused()
    await page.keyboard.press('Enter')
    expect((await headings(page)).slice(-2)).toEqual([last, before])
    // What is received meanwhile changes nothing of what is being moved.
    await act(page, 'change', 'personal_group/viewer/other', { name: 'Elsewhere', position: 'X' })
    await act(page, 'redraw')
    expect(await headings(page)).toHaveLength(all.length)
    await page.keyboard.press('Escape')
    await expect(arrows(page)).toHaveCount(0)
    await expect(title(page)).toHaveText(last)
    expect(await page.evaluate(() => document.activeElement !== document.body)).toBe(true)
    expect(await act(page, 'asked')).toEqual([])

    // The new order stays in sight while it is written, and goes when it cannot be.
    await act(page, 'hold')
    await act(page, 'end', 'gone')
    await move()
    await press(page, 'Monter')
    await press(page, 'Valider')
    await press(page, 'Valider')
    await press(page, 'Annuler')
    expect((await headings(page)).slice(-2)).toEqual([last, before])
    await act(page, 'goOn')
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    expect(await act(page, 'asked')).toHaveLength(1)

    await act(page, 'hold', false)
    await act(page, 'end', 'made')
    await move()
    await press(page, 'Monter')
    await press(page, 'Valider')
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await toGroups(page)
    expect((await titles(page)).slice(-2)).toEqual([last, before])
  })
})

test('a group goes to an end of those of its kind at once', async ({ page }) => {
  await withList(page, async () => {
    const all = await titles(page)
    const made = all.slice(all.indexOf('Belgique'))
    const last = all.at(-1)!
    await openGroup(page, last)
    await openMenu(page)
    await pick(page, 'Déplacer dans la liste')
    await expect(arrows(page).getByRole('button', { name: 'À la fin' })).toHaveAttribute('aria-disabled', 'true')
    await press(page, 'En tête')
    await expect(arrows(page).getByRole('button', { name: 'En tête' })).toBeFocused()
    await expect(arrows(page).getByRole('button', { name: 'En tête' })).toHaveAttribute('aria-disabled', 'true')
    await expect(arrows(page).getByRole('status')).toContainText('1')
    await expect(page.locator('.channels h2', { hasText: last })).toBeInViewport()
    await press(page, 'À la fin')
    expect((await headings(page)).at(-1)).toBe(last)
    await press(page, 'En tête')
    await press(page, 'Valider')
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await toGroups(page)
    expect((await titles(page)).slice(all.length - made.length)).toEqual([last, ...made.slice(0, -1)])
  })
})

test('a name that is asked for, a move and what is told fit a phone in every language', async ({ page }) => {
  test.setTimeout(150_000)
  await withList(page, async () => {
    for (const language of languages) {
      await act(page, 'show', language)
      const seen = async (what: string) => {
        await expectToFit(page, `${language}, ${what}`)
        await expectAccessible(page, `${language}, ${what}`)
      }
      await groups(page).nth(1).getByRole('link').click()
      await openMenu(page)
      await sheet(page).locator('.menu button').first().click()
      await sheet(page).getByRole('textbox').fill('')
      await page.keyboard.press('Enter')
      await seen('a name')
      await page.keyboard.press('Escape')
      await openMenu(page)
      await sheet(page).locator('.menu button').nth(1).click()
      await expect(page.locator('.move')).toBeVisible()
      await seen('a move')
      await page.keyboard.press('Escape')
      await page.goBack()
      await act(page, 'end', 'wrongClock')
      await groups(page).nth(0).getByRole('link').click()
      await lines(page).first().locator('.open').click()
      // To move it, before its qualities and what hides it.
      await sheet(page).locator('.menu button').nth(-3).click()
      await seen('where to')
      await page.keyboard.press('Escape')
      await lines(page).first().locator('.open').click()
      await sheet(page).getByRole('button', { name: hide[language], exact: true }).click()
      await sheet(page).locator('.menu button').first().click()
      await expect(page.locator('.toast')).toBeVisible()
      await seen('what is told')
      await act(page, 'end', 'made')
      await page.goBack()
    }
  })
})

test('a list that is read again before it has the gesture does not lose the place of the keyboard', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await act(page, 'hold')
    await button(page, 'My cartoons').press('Enter')
    await sheet(page).getByRole('button', { name: 'Masquer…' }).press('Enter')
    await sheet(page).getByRole('button', { name: 'Masquer My cartoons', exact: true }).press('Enter')
    await expect(sheet(page)).toHaveCount(0)
    // A sending ends in the middle of it, then the gesture.
    await act(page, 'redraw')
    await act(page, 'goOn')
    await expect(line(page, 'My cartoons')).toHaveCount(0)
    await expect(page.locator('.lines :focus')).toHaveCount(1)

    // Its button goes away as soon as it is pressed; the focus goes on from there when the channel is back.
    await act(page, 'hold', false)
    await undo(page).press('Enter')
    await expect(line(page, 'My cartoons')).toBeVisible()
    await expect(page.locator('.lines :focus')).toHaveCount(1)
  })
})

test('the groups that a channel is put in are those that the TV has it in', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await does(page, 'My cartoons', 'Ajouter à « Evening »')
    await expect(told(page)).toContainText('Ajouté à « Evening » : My cartoons')
    await toGroups(page)
    expect(await namesIn(page, 'Evening')).toEqual(['My cartoons'])
    expect(await namesIn(page, 'France')).toEqual(['Gamma', 'Gamma', 'My cartoons'])
  })
})
