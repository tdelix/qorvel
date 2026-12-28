import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { expectAccessible, expectToFit, focused, test } from './checks.ts'
import type { Actions } from './list/page.tsx'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
const withList = (page: Page, use: () => Promise<void>) =>
  withBuiltPage(page, 'tests/list', async (address) => {
    await openPage(page, address)
    await act(page, 'small')
    await act(page, 'show')
    await use()
  })
const menuOf = (page: Page, name: string, at = 0) => page.getByRole('button', { name: `Actions sur ${name}`, exact: true }).nth(at)
const sheet = (page: Page) => page.getByRole('dialog')
const entries = (page: Page) => sheet(page).locator('.menu button').allTextContents()

test('a channel and a group each have a menu, in the words of the TV', async ({ page }) => {
  await withList(page, async () => {
    await menuOf(page, 'Beta Info').click()
    await expect(sheet(page)).toHaveAccessibleName('Beta Info')
    expect(await entries(page)).toEqual(['Retirer des favoris', 'Ajouter à une playlist…', 'Ajouter à « Evening »', 'Nouveau groupe avec cette chaîne', 'Renommer', 'Déplacer dans la liste', 'Masquer…', 'Sélectionner plusieurs'])
    await sheet(page).getByRole('button', { name: 'Masquer…' }).click()
    expect(await entries(page)).toEqual(['Masquer Beta Info', 'Masquer le thème « Infos »'])
    await expect(sheet(page)).toHaveAccessibleName('Beta Info')
    await sheet(page).getByRole('button', { name: 'Masquer Beta Info' }).click()
    await expect(sheet(page)).toHaveCount(0)

    await menuOf(page, 'Pays inconnu').click()
    expect(await entries(page)).toEqual(['Déplacer dans la liste', 'Masquer le pays « Pays inconnu »', 'Nouveau groupe', 'Nouvelle playlist', 'Sélectionner plusieurs'])
    await sheet(page).getByRole('button', { name: 'Masquer le pays' }).click()

    await menuOf(page, 'Evening').click()
    expect(await entries(page)).toEqual(['Renommer', 'Déplacer dans la liste', 'Supprimer « Evening »', 'Nouveau groupe', 'Nouvelle playlist', 'Sélectionner plusieurs'])
    await sheet(page).getByRole('button', { name: 'Annuler' }).click()

    const [channel, country] = await act(page, 'chosen')
    expect(channel).toEqual(['hideChannel', null, 'favorites', 'channel/main/b'])
    expect(country).toEqual(['hide', 'country/', 'country/', null])
    expect(await act(page, 'chosen')).toHaveLength(2)
  })
})

test('a menu is opened, gone through and left with the keyboard, which goes on from where it was', async ({ page }) => {
  await withList(page, async () => {
    const button = menuOf(page, 'Epsilon')
    await button.focus()
    await page.keyboard.press('Enter')
    await expect(sheet(page)).toBeVisible()
    const all = await sheet(page).getByRole('button').count()
    const names = new Set<string>()
    for (let at = 0; at < all; at++) {
      const its = (await focused(page))!
      expect(its.isSeen, `${its.name}`).toBe(true)
      names.add(its.name!)
      await page.keyboard.press('Tab')
    }
    expect(names.size).toBe(all)
    await page.keyboard.press('Escape')
    await expect(sheet(page)).toHaveCount(0)
    await expect(button).toBeFocused()
    // A touch beside it leaves it too.
    await button.click()
    await page.mouse.click(10, 10)
    await expect(sheet(page)).toHaveCount(0)
    expect(await act(page, 'chosen')).toEqual([])
  })
})

test('what may be hidden from a channel is behind one line, which leaving it comes back to', async ({ page }) => {
  await withList(page, async () => {
    const [button, line] = [menuOf(page, 'Epsilon'), sheet(page).getByRole('button', { name: 'Masquer…' })]
    await button.click()
    await line.focus()
    await page.keyboard.press('Enter')
    await expect(sheet(page).getByRole('button', { name: 'Masquer Epsilon' })).toBeFocused()
    await expect(sheet(page)).toHaveCount(1)
    await page.keyboard.press('Escape')
    await expect(line).toBeFocused()
    await line.click()
    await sheet(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(line).toBeFocused()
    await page.keyboard.press('Escape')
    await expect(sheet(page)).toHaveCount(0)
    await expect(button).toBeFocused()
    // Opened again, it starts from its first line.
    await button.click()
    await expect(sheet(page).locator('.menu button').first()).toBeFocused()
    expect(await act(page, 'chosen')).toEqual([])
  })
})

test('a keyboard goes from menu to menu down a long list, whose lines are drawn as it goes', async ({ page }) => {
  await withBuiltPage(page, 'tests/list', async (address) => {
    await openPage(page, address)
    await act(page, 'many', 300)
    await act(page, 'show')
    await page.locator('.more').first().focus()
    // From a heading to each of its lines, then to the next heading: none is passed over.
    let [place, of] = [0, 0]
    for (let at = 0; at < 120; at++) {
      await page.keyboard.press('Tab')
      const its = await page.evaluate(() => {
        const [button, line] = [document.activeElement!, document.activeElement!.closest('li')]
        return { isMenu: button.matches('.more'), place: Number(line?.getAttribute('aria-posinset') ?? 0), of: Number(line?.getAttribute('aria-setsize') ?? 0) }
      })
      expect(its.isMenu).toBe(true)
      expect(its.place, `after ${place} of ${of}`).toBe(at > 0 && place === of ? 0 : place + 1)
      ;({ place, of } = its.place === 0 ? { place: 0, of: -1 } : its)
    }
    expect((await focused(page))!.isSeen).toBe(true)
  })
})

test('the menu of what goes away meanwhile goes with it, and that of what stays does not', async ({ page }) => {
  await withList(page, async () => {
    await menuOf(page, 'Epsilon').click()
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
  test.setTimeout(60_000)
  await withList(page, async () => {
    for (const language of languages) {
      await act(page, 'show', language)
      await page.locator('.channels li .more').first().click()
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

const told = (page: Page) => page.locator('.told')
const undo = (page: Page) => told(page).getByRole('button', { name: 'Annuler' })
const pick = async (page: Page, name: string, entry: string, at = 0) => {
  await menuOf(page, name, at).click()
  if (entry === `Masquer ${name}`) await sheet(page).getByRole('button', { name: 'Masquer…' }).click()
  await sheet(page).getByRole('button', { name: entry }).click()
}
const headings = (page: Page) => page.locator('.channels h2').allTextContents()
const linesOf = (page: Page, group: string) => page.locator('.channels section', { has: page.getByRole('heading', { name: group, exact: true }) }).locator('li b').allTextContents()

test('a gesture is told, and taken back from there', async ({ page }) => {
  await withList(page, async () => {
    await pick(page, 'Epsilon', 'Ajouter aux favoris')
    await expect(told(page)).toContainText('Ajouté aux favoris : Epsilon')
    expect(await linesOf(page, 'Favoris')).toContain('Epsilon')
    await undo(page).focus()
    await page.keyboard.press('Enter')
    await expect(told(page)).toHaveText('Annulé')
    expect(await linesOf(page, 'Favoris')).not.toContain('Epsilon')
    expect((await focused(page))!.name).toBe('Actions sur Epsilon')
    expect(await act(page, 'asked')).toEqual([{ does: 'addFavourite' }, { does: 'undo' }])
  })
})

test('the last gesture alone can be taken back, for eight seconds or as long as its button has the focus', async ({ page }) => {
  await page.clock.install()
  await withList(page, async () => {
    await pick(page, 'Epsilon', 'Ajouter aux favoris')
    await expect(undo(page)).toBeVisible()
    await page.clock.runFor(5000)
    await pick(page, 'My cartoons', 'Masquer My cartoons')
    await expect(told(page)).toContainText('Chaîne masquée')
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
    await act(page, 'hold')
    await pick(page, 'Epsilon', 'Ajouter aux favoris')
    await act(page, 'hold', false)
    await pick(page, 'My cartoons', 'Masquer My cartoons')
    await expect(told(page)).toContainText('Chaîne masquée')
    await act(page, 'goOn')
    await expect.poll(() => linesOf(page, 'Favoris')).toContain('Epsilon')
    await expect(told(page)).toContainText('Chaîne masquée')
  })
})

test('the focus goes on from what is left when a line, or a group, goes away', async ({ page }) => {
  await withList(page, async () => {
    const [first, second] = await linesOf(page, 'Favoris')
    await pick(page, second!, `Masquer ${second}`)
    await expect(told(page)).toContainText('Chaîne masquée')
    expect((await focused(page))!.name).toBe(`Actions sur ${first}`)
    const last = (await headings(page)).at(-1)!
    const before = (await headings(page)).at(-2)!
    await pick(page, last, 'Masquer le pays')
    await expect(told(page)).toContainText('Pays masqué')
    expect((await focused(page))!.name).toBe(`Actions sur ${before}`)
  })
})

test('what cannot be made is said, with nothing to take back', async ({ page }) => {
  await withList(page, async () => {
    for (const [end, words] of [
      ['gone', 'Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.'],
      ['wrongClock', 'Rien n’a été modifié : la date et l’heure de cet appareil sont fausses.'],
    ] as const) {
      await act(page, 'end', end)
      await pick(page, 'Epsilon', 'Ajouter aux favoris')
      await expect(told(page)).toHaveText(words)
    }
    await act(page, 'end', 'made')
    await pick(page, 'Evening', 'Renommer')
    await sheet(page).getByRole('textbox').fill('Night')
    await page.keyboard.press('Enter')
    await expect(told(page)).toContainText('Nouveau nom : Night')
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
      await pick(page, 'Epsilon', 'Ajouter aux favoris')
      await act(page, 'end', 'failed')
      await undo(page).click()
      await expect(told(page)).toContainText('La modification n’a pas pu être enregistrée.')
      expect(await linesOf(page, 'Favoris')).toContain('Epsilon')
      await act(page, 'end', 'made')
      await undo(page).click()
      await expect(told(page)).toHaveText('Annulé')
      expect(await linesOf(page, 'Favoris')).not.toContain('Epsilon')

      await pick(page, 'Epsilon', 'Ajouter aux favoris')
      await act(page, 'end', 'gone')
      await undo(page).click()
      await expect(told(page)).toHaveText('Rien n’a été annulé : la liste a changé entre-temps.')
    })
  })

  test('it is said', async ({ page }) => {
    await withList(page, async () => {
      await act(page, 'end', 'failed')
      await pick(page, 'Epsilon', 'Ajouter aux favoris')
      await expect(told(page)).toHaveText('La modification n’a pas pu être enregistrée.')
    })
  })
})

test('a child hides without being able to show it again, and takes back the rest', async ({ page }) => {
  await withList(page, async () => {
    await act(page, 'child')
    await act(page, 'redraw')
    await pick(page, 'Pays inconnu', 'Masquer le pays')
    await expect(told(page)).toHaveText('Pays masqué : Pays inconnu')
    await pick(page, 'Beta Info', 'Masquer Beta Info')
    await expect(told(page)).toHaveText('Chaîne masquée : Beta Info')
    await pick(page, 'Evening', 'Supprimer')
    await expect(undo(page)).toBeVisible()
  })
})

test('a new group is given a name that is free, or the one that is typed', async ({ page }) => {
  await withList(page, async () => {
    await act(page, 'change', 'personal_group/viewer/other', { name: 'Mon groupe 1', position: 'X' })
    await act(page, 'redraw')
    const button = menuOf(page, 'Epsilon')
    await pick(page, 'Epsilon', 'Nouveau groupe avec cette chaîne')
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
    await expect(button).toBeFocused()
    expect(await act(page, 'asked')).toEqual([{ does: 'newGroup', name: 'Morning' }])
    expect(await headings(page)).toContain('Morning')
  })
})

test('what is being typed stays as it is, with the finger where it was, whatever is received meanwhile', async ({ page }) => {
  await withList(page, async () => {
    await pick(page, 'Epsilon', 'Nouveau groupe avec cette chaîne')
    const field = sheet(page).getByRole('textbox', { name: 'Nom du groupe' })
    await page.keyboard.type('Mor')
    await act(page, 'change', 'channel_meta/main/d', { name: 'Renamed elsewhere' })
    await act(page, 'redraw')
    // The line whose menu was opened goes away.
    await act(page, 'hide', 'country/')
    await act(page, 'redraw')
    await expect(page.locator('.channels').getByText('Epsilon', { exact: true })).toHaveCount(0)
    await expect(field).toBeFocused()
    await page.keyboard.type('ning')
    await expect(field).toHaveValue('Morning')
  })
})

test('a name is changed, left as it is, or given back to the provider', async ({ page }) => {
  await withList(page, async () => {
    await pick(page, 'My cartoons', 'Renommer')
    await expect(sheet(page)).toContainText('Nom donné par le fournisseur : FR: Delta Junior')
    await page.keyboard.press('Enter')
    await expect(sheet(page)).toHaveCount(0)
    expect(await act(page, 'asked')).toEqual([])

    await pick(page, 'My cartoons', 'Renommer')
    await page.keyboard.type(' 2')
    await page.keyboard.press('Enter')
    await expect(told(page)).toContainText('Nouveau nom : My cartoons 2')
    await pick(page, 'My cartoons 2', 'Renommer')
    await sheet(page).getByRole('button', { name: 'Nom d’origine' }).click()
    await expect(told(page)).toContainText('Nom d’origine')
    await expect(menuOf(page, 'Delta Junior')).toBeFocused()
    await pick(page, 'Delta Junior', 'Renommer')
    await expect(sheet(page).getByRole('button', { name: 'Nom d’origine' })).toHaveCount(0)
    expect(await act(page, 'asked')).toEqual([{ does: 'rename', name: 'My cartoons 2' }, { does: 'rename', name: null }])
  })
})

const bar = (page: Page) => page.getByRole('group', { name: 'Déplacer dans la liste' })
/** Also a button that does nothing now, which Playwright would wait for. */
const press = (page: Page, name: string) => bar(page).getByRole('button', { name }).click({ force: true })

test('a channel is moved with the arrows, and written once, when that is asked', async ({ page }) => {
  await withList(page, async () => {
    const [first, second] = await linesOf(page, 'Favoris')
    await pick(page, first!, 'Déplacer dans la liste')
    await expect(bar(page).getByRole('status')).toHaveText(`${first}, 1 sur 2`)
    await expect(bar(page).getByRole('button', { name: 'Descendre' })).toBeFocused()
    // At the end of the list, it stays there.
    await press(page, 'Monter')
    await expect(bar(page).getByRole('status')).toHaveText(`${first}, 1 sur 2`)
    await press(page, 'Descendre')
    await expect(bar(page).getByRole('status')).toHaveText(`${first}, 2 sur 2`)
    expect(await linesOf(page, 'Favoris')).toEqual([second, first])
    await expect(page.locator('.channels [aria-current]')).toContainText(first!)
    await press(page, 'Annuler')
    expect(await linesOf(page, 'Favoris')).toEqual([first, second])
    await expect(menuOf(page, first!)).toBeFocused()
    // Back where it was, there is nothing to write either.
    await pick(page, first!, 'Déplacer dans la liste')
    await press(page, 'Descendre')
    await press(page, 'Monter')
    await press(page, 'Valider')
    await expect(bar(page)).toHaveCount(0)
    expect(await act(page, 'asked')).toEqual([])

    await pick(page, first!, 'Déplacer dans la liste')
    await press(page, 'Descendre')
    await press(page, 'Valider')
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    expect(await linesOf(page, 'Favoris')).toEqual([second, first])
    await expect(menuOf(page, first!)).toBeFocused()
    expect(await act(page, 'asked')).toEqual([{ does: 'move', after: idOf[second!], before: null }])
  })
})
const idOf: Record<string, string> = { Alpha: 'channel/main/a-hd', 'Beta Info': 'channel/main/b' }

test('a group is moved among those of its kind, whose channels are out of the way meanwhile', async ({ page }) => {
  await withList(page, async () => {
    const all = await headings(page)
    const [last, before] = [all.at(-1)!, all.at(-2)!]
    await pick(page, last, 'Déplacer dans la liste')
    await expect(page.locator('.channels li')).toHaveCount(0)
    await expect(bar(page).getByRole('button', { name: 'Monter' })).toBeFocused()
    await page.keyboard.press('Enter')
    expect((await headings(page)).slice(-2)).toEqual([last, before])
    // What is received meanwhile changes nothing of what is being moved.
    await act(page, 'change', 'personal_group/viewer/other', { name: 'Elsewhere', position: 'X' })
    await act(page, 'redraw')
    expect(await headings(page)).toHaveLength(all.length)
    await page.keyboard.press('Escape')
    await expect(bar(page)).toHaveCount(0)
    expect(await headings(page)).toHaveLength(all.length + 1)
    await expect(menuOf(page, last)).toBeFocused()
    expect((await focused(page))!.isSeen).toBe(true)
  })
})

test('the new order stays in sight while it is written, and goes when it cannot be', async ({ page }) => {
  await withList(page, async () => {
    const order = await linesOf(page, 'Favoris')
    await act(page, 'hold')
    await act(page, 'end', 'gone')
    await pick(page, order[0]!, 'Déplacer dans la liste')
    await press(page, 'Descendre')
    await press(page, 'Valider')
    await press(page, 'Valider')
    await press(page, 'Monter')
    await press(page, 'Annuler')
    expect(await linesOf(page, 'Favoris')).toEqual([...order].reverse())
    await act(page, 'goOn')
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    expect(await linesOf(page, 'Favoris')).toEqual(order)
    expect(await act(page, 'asked')).toHaveLength(1)
  })
})

test('what is moved stays in sight down a long list, and is found again once left', async ({ page }) => {
  await withBuiltPage(page, 'tests/list', async (address) => {
    await openPage(page, address)
    await act(page, 'many', 1500)
    await act(page, 'show')
    const name = (await linesOf(page, 'Favoris'))[0]!
    await pick(page, name, 'Déplacer dans la liste')
    const isInSight = () =>
      page.evaluate(() => {
        const its = document.querySelector('.channels [aria-current]')!.getBoundingClientRect()
        return its.top >= document.querySelector('.list-head')!.getBoundingClientRect().bottom - 1 && its.bottom <= document.querySelector('main')!.getBoundingClientRect().bottom + 1
      })
    for (let at = 0; at < 30; at++) {
      await page.keyboard.press('Enter')
      expect(await isInSight(), `after ${at + 1}`).toBe(true)
    }
    await bar(page).getByRole('button', { name: 'Monter' }).focus()
    for (let at = 0; at < 20; at++) {
      await page.keyboard.press('Enter')
      expect(await isInSight(), `after ${at + 1} back`).toBe(true)
    }
    await page.keyboard.press('Escape')
    await expect(menuOf(page, name)).toBeFocused()
    expect((await focused(page))!.isSeen).toBe(true)
  })
})

test('a name that is asked for, a move and what is told fit a phone in every language', async ({ page }) => {
  test.setTimeout(120_000)
  await withList(page, async () => {
    for (const language of languages) {
      await act(page, 'show', language)
      const open = () => page.locator('.channels section').nth(1).locator('.more').first().click()
      await open()
      await sheet(page).locator('.menu button').first().click()
      await sheet(page).getByRole('textbox').fill('')
      await page.keyboard.press('Enter')
      await expectToFit(page, `${language}, a name`)
      await expectAccessible(page, `${language}, a name`)
      await page.keyboard.press('Escape')
      await page.locator('.channels li .more').first().click()
      await sheet(page).locator('.menu button').nth(-3).click()
      await expect(page.locator('.move')).toBeVisible()
      await expectToFit(page, `${language}, a move`)
      await expectAccessible(page, `${language}, a move`)
      await page.keyboard.press('Escape')
      await act(page, 'end', 'wrongClock')
      await page.locator('.channels li .more').first().click()
      await sheet(page).getByRole('button', { name: hide[language], exact: true }).click()
      await sheet(page).locator('.menu button').first().click()
      await expect(page.locator('.toast')).toBeVisible()
      await expectToFit(page, `${language}, what is told`)
      await expectAccessible(page, `${language}, what is told`)
      await act(page, 'end', 'made')
    }
  })
})

test('a list that is read again before it has the gesture does not lose the place of the keyboard', async ({ page }) => {
  await withList(page, async () => {
    const press = async (name: string, entry: string) => {
      await menuOf(page, name).press('Enter')
      await sheet(page).getByRole('button', { name: 'Masquer…' }).press('Enter')
      await sheet(page).getByRole('button', { name: entry, exact: true }).press('Enter')
      await expect(sheet(page)).toHaveCount(0)
    }
    /** A sending ends in the middle of it, then the gesture. */
    const readAgain = async () => {
      await act(page, 'redraw')
      await act(page, 'goOn')
    }
    await act(page, 'hold')
    await press('Epsilon', 'Masquer Epsilon')
    await readAgain()
    await expect(menuOf(page, 'Epsilon')).toHaveCount(0)
    await expect(page.locator('.channels :focus')).toHaveCount(1)

    // Its button goes away as soon as it is pressed; the focus goes on from there when the channel is back.
    await act(page, 'hold', false)
    await page.locator('.told').getByRole('button', { name: 'Annuler' }).press('Enter')
    await expect(menuOf(page, 'Epsilon')).toBeVisible()
    await expect(page.locator('.channels :focus')).toHaveCount(1)
  })
})
