import { expect, type Locator, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { expectAccessible, expectToFit, focused, tabTo, test } from './checks.ts'
import { Finger, middle } from './finger.ts'
import type { Actions } from './list/page.tsx'
import { actOn, openPage } from './page-actions.ts'

// Several channels, several groups, at once.

const act = actOn<Actions>()
const withList = (page: Page, use: (finger: Finger) => Promise<void>, count = 0) =>
  withBuiltPage(page, 'tests/list', async (address) => {
    await openPage(page, address)
    if (count) await act(page, 'many', count)
    else await act(page, 'small')
    // A line for each quality: the more of them.
    await act(page, 'change', 'layout/viewer', { group_variants: 0 })
    await act(page, 'show')
    await use(new Finger(page, await page.context().newCDPSession(page)))
  })

const section = (page: Page, group: string) => page.locator('.channels section', { has: page.getByRole('heading', { name: group, exact: true }) })
const namesOf = (page: Page, group: string) => section(page, group).locator('li b').allTextContents()
const headings = (page: Page) => page.locator('.channels h2').allTextContents()
const box = (page: Page, group: string, at?: number) => (at === undefined ? section(page, group).locator('.heading').getByRole('checkbox') : section(page, group).locator('li').nth(at).getByRole('checkbox'))
const sheet = (page: Page) => page.getByRole('dialog')
const told = (page: Page) => page.locator('.told')
const undo = (page: Page) => told(page).getByRole('button', { name: 'Annuler' })
const bar = (page: Page) => page.getByRole('group', { name: 'Sélectionner plusieurs' })
const count = (page: Page) => bar(page).getByRole('status')
const does = (page: Page, name: string) => bar(page).getByRole('button', { name, exact: true })
const more = async (page: Page, entry: string) => {
  await does(page, 'Autres actions').click()
  await sheet(page).getByRole('button', { name: entry, exact: true }).click()
}
const actions = (page: Page) => bar(page).getByRole('button').allTextContents()
const others = async (page: Page) => {
  await does(page, 'Autres actions').click()
  const all = await sheet(page).locator('.menu button').allTextContents()
  await page.keyboard.press('Escape')
  return all
}
/** From the menu of a line, or of a heading. */
const select = async (page: Page, group: string, at?: number) => {
  await (at === undefined ? section(page, group).locator('.heading') : section(page, group).locator('li').nth(at)).locator('.more').click()
  await sheet(page).getByRole('button', { name: 'Sélectionner plusieurs' }).click()
}
const line = (page: Page, group: string, at: number) => section(page, group).locator('li').nth(at)

test('the menu of a channel has several ticked, itself first, and gives the menus back at the end', async ({ page }) => {
  await withList(page, async () => {
    await select(page, 'France', 2)
    await expect(count(page)).toHaveText('1 chaîne cochée')
    await expect(box(page, 'France', 2)).toBeChecked()
    await expect(box(page, 'France', 2)).toHaveAccessibleName('My cartoons')
    await expect(box(page, 'France', 2)).toBeFocused()
    // The bar did not come over it.
    expect((await box(page, 'France', 2).boundingBox())!.y + 48).toBeLessThanOrEqual((await bar(page).boundingBox())!.y)
    await expect(page.locator('.channels .more')).toHaveCount(0)
    // The favourites are not ticked themselves, their channels are.
    await expect(box(page, 'Favoris')).toHaveCount(0)
    await expect(box(page, 'Evening')).toHaveCount(1)
    // A touch on the name does as well.
    await line(page, 'Belgique', 0).locator('b').click()
    await expect(count(page)).toHaveText('2 chaînes cochées')
    // It is ticked wherever it is seen.
    await expect(section(page, 'Favoris').getByRole('checkbox', { name: 'Alpha' }).first()).toBeChecked()
    await section(page, 'Belgique').locator('h2').click()
    await expect(box(page, 'Belgique')).toHaveAccessibleName('Belgique')
    await expect(count(page)).toHaveText('2 chaînes et 1 groupe cochés')
    await box(page, 'Belgique').click()
    await box(page, 'Belgique', 0).click()
    await box(page, 'France', 2).click()
    await expect(count(page)).toHaveText('Aucun élément coché')
    expect(await actions(page)).toEqual(['Autres actions', 'Terminer'])
    await does(page, 'Terminer').click()
    await expect(bar(page)).toHaveCount(0)
    expect((await focused(page))!.name).toBe('Actions sur My cartoons')
    expect(await act(page, 'asked')).toEqual([])
  })
})

test('what is offered holds for all that is ticked', async ({ page }) => {
  await withList(page, async () => {
    await select(page, 'France', 2)
    expect(await actions(page)).toEqual(['Autres actions', 'Terminer', 'Masquer', 'En tête', 'Groupe…'])
    expect(await others(page)).toEqual(['Déplacer en bloc', 'Ajouter aux favoris', 'Tout cocher dans « France »', 'Tout décocher'])
    await box(page, 'Belgique', 0).click()
    expect(await actions(page)).toEqual(['Autres actions', 'Terminer', 'Masquer', 'Groupe…'])
    await more(page, 'Tout cocher dans « Belgique »')
    await expect(count(page)).toHaveText('4 chaînes cochées')
    expect(await others(page)).toEqual(['Ajouter aux favoris', 'Tout décocher'])
    await more(page, 'Tout décocher')
    await expect(count(page)).toHaveText('Aucun élément coché')
    await box(page, 'Evening').click()
    await expect(count(page)).toHaveText('1 groupe coché. Aucune action commune à cette sélection')
    await box(page, 'Evening').click()
    await box(page, 'Belgique').click()
    expect(await actions(page)).toEqual(['Autres actions', 'Terminer', 'Masquer'])
    expect(await others(page)).toEqual(['Déplacer en bloc', 'Tout cocher dans « Belgique »', 'Tout décocher'])
  })
})

test('several are hidden at once, told once and shown again at once', async ({ page }) => {
  await withList(page, async () => {
    const [france, favourites, all] = [await namesOf(page, 'France'), await namesOf(page, 'Favoris'), await headings(page)]
    await select(page, 'France', 0)
    await box(page, 'France', 2).click()
    await box(page, 'Belgique', 0).click()
    await box(page, 'Pays inconnu').click()
    await does(page, 'Masquer').click()
    await expect(told(page)).toContainText('3 chaînes et 1 groupe masqués')
    await expect(bar(page)).toHaveCount(0)
    expect(await namesOf(page, 'France')).toEqual([france[1]])
    expect(await headings(page)).not.toContain('Pays inconnu')
    expect(await act(page, 'asked')).toEqual([{ does: 'hide', channels: [expect.any(String), expect.any(String), 'channel/main/d'], groups: ['country/'] }])
    expect((await focused(page))!.name).toMatch(/^Actions sur /)
    await undo(page).click()
    await expect(told(page)).toHaveText('Annulé')
    expect([await namesOf(page, 'France'), await namesOf(page, 'Favoris'), await headings(page)]).toEqual([france, favourites, all])
    expect(await act(page, 'asked')).toHaveLength(2)
  })
})

/** Counts what a thumb does. */
const counted = () => {
  let taps = 0
  return { tap: async (its: Locator) => (taps++, its.click()), taps: () => taps }
}

test('it takes no more touches than it has to', async ({ page }) => {
  await withList(page, async () => {
    const opened = async (group: string, at?: number) => {
      const { tap, taps } = counted()
      await tap((at === undefined ? section(page, group).locator('.heading') : line(page, group, at)).locator('.more'))
      await tap(sheet(page).getByRole('button', { name: 'Sélectionner plusieurs' }))
      return { tap, taps }
    }
    const top = await opened('France', 2)
    await top.tap(does(page, 'En tête'))
    await expect(told(page)).toContainText('1 chaîne en tête de « France »')
    expect(top.taps()).toBe(3)
    expect((await namesOf(page, 'France'))[0]).toBe('My cartoons')

    const group = await opened('France', 0)
    await group.tap(box(page, 'France', 1))
    await group.tap(box(page, 'Belgique', 1))
    await group.tap(does(page, 'Groupe…'))
    await group.tap(sheet(page).getByRole('button', { name: 'Nouveau groupe…' }))
    await group.tap(sheet(page).getByRole('button', { name: 'Enregistrer' }))
    await expect(told(page)).toContainText('Groupe « Mon groupe 1 » créé avec 3 chaînes')
    expect(group.taps()).toBe(7)
    expect(await namesOf(page, 'Mon groupe 1')).toHaveLength(3)

    const hide = await opened('Pays inconnu', 0)
    await hide.tap(does(page, 'Masquer'))
    await expect(told(page)).toContainText('1 chaîne masquée')
    expect(hide.taps()).toBe(3)

    // A whole theme.
    await page.getByRole('button', { name: 'Thème', exact: true }).click()
    const theme = await opened('Sport')
    await theme.tap(does(page, 'Masquer'))
    await expect(told(page)).toContainText('1 groupe masqué')
    expect(theme.taps() + 1).toBe(4)
  })
})

test('channels go to a group and leave it, become favourites and are so no more', async ({ page }) => {
  await withList(page, async () => {
    await select(page, 'France', 0)
    await box(page, 'France', 2).click()
    await does(page, 'Groupe…').click()
    await expect(sheet(page)).toHaveAccessibleName('2 chaînes cochées')
    await sheet(page).getByRole('button', { name: 'Evening' }).click()
    await expect(told(page)).toContainText('2 chaînes ajoutées à « Evening »')
    expect(await namesOf(page, 'Evening')).toHaveLength(2)

    // One of the three is there already, and is not counted.
    await select(page, 'France', 0)
    await box(page, 'France', 1).click()
    await does(page, 'Groupe…').click()
    await sheet(page).getByRole('button', { name: 'Evening' }).click()
    await expect(told(page)).toContainText('1 chaîne ajoutée à « Evening »')

    await select(page, 'Evening', 0)
    await box(page, 'Evening', 1).click()
    await more(page, 'Retirer du groupe personnel')
    await expect(told(page)).toContainText('2 chaînes retirées de « Evening »')
    expect(await namesOf(page, 'Evening')).toHaveLength(1)

    const before = await namesOf(page, 'Favoris')
    await select(page, 'Belgique')
    await more(page, 'Tout cocher dans « Belgique »')
    await more(page, 'Ajouter aux favoris')
    await expect(told(page)).toContainText('1 chaîne ajoutée aux favoris')
    // Last, whatever was there before.
    expect((await namesOf(page, 'Favoris')).slice(0, before.length)).toEqual(before)
    await select(page, 'Favoris', 0)
    await box(page, 'Favoris', 1).click()
    await more(page, 'Retirer des favoris')
    await expect(told(page)).toContainText('2 chaînes retirées des favoris')
    expect(await namesOf(page, 'Favoris')).toHaveLength(before.length - 1)
  })
})

test('several are moved together with the arrows, and are still ticked when that is given up', async ({ page }) => {
  await withList(page, async () => {
    const all = await namesOf(page, 'France')
    expect(all).toEqual(['Gamma', 'Gamma', 'My cartoons'])
    await select(page, 'France', 2)
    await box(page, 'France', 0).click()
    await more(page, 'Déplacer en bloc')
    const arrows = page.getByRole('group', { name: 'Déplacer dans la liste' })
    await expect(arrows.getByRole('status')).toHaveText('2 chaînes, 1 sur 2')
    // They are together at once.
    expect(await namesOf(page, 'France')).toEqual(['Gamma', 'My cartoons', 'Gamma'])
    await expect(page.locator('.channels li[aria-current]')).toHaveCount(2)
    await arrows.getByRole('button', { name: 'Annuler' }).click()
    await expect(count(page)).toHaveText('2 chaînes cochées')
    expect(await namesOf(page, 'France')).toEqual(all)
    expect(await act(page, 'asked')).toEqual([])
    await more(page, 'Déplacer en bloc')
    await arrows.getByRole('button', { name: 'Descendre' }).click()
    expect(await namesOf(page, 'France')).toEqual(['Gamma', 'Gamma', 'My cartoons'])
    await arrows.getByRole('button', { name: 'Valider' }).click()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await expect(bar(page)).toHaveCount(0)
    expect(await act(page, 'asked')).toMatchObject([{ does: 'move', group: 'country/FR', after: expect.any(String), before: null }])

    // Two countries, before the third.
    await select(page, 'France')
    await box(page, 'Pays inconnu').click()
    await more(page, 'Déplacer en bloc')
    await expect(arrows.getByRole('status')).toHaveText('2 groupes, 2 sur 2')
    await arrows.getByRole('button', { name: 'Monter' }).click()
    await arrows.getByRole('button', { name: 'Valider' }).click()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    expect((await headings(page)).slice(-3)).toEqual(['France', 'Pays inconnu', 'Belgique'])
  })
})

test('a handle takes along those ticked with its line, and one that is not ticked goes alone', async ({ page }) => {
  await withList(
    page,
    async (finger) => {
      const group = 'Belgique'
      await section(page, group).locator('h2').evaluate((heading) => heading.scrollIntoView())
      // With their qualities: several have one name.
      const nine = () => section(page, group).locator('li span').evaluateAll((lines) => lines.slice(0, 9).map((line) => line.textContent))
      await expect.poll(async () => (await nine()).length).toBe(9)
      const names = await nine()
      expect(new Set(names).size).toBe(9)
      await select(page, group, 1)
      await box(page, group, 4).click()
      await box(page, group, 5).click()
      const grip = line(page, group, 4).locator('.handle')
      await finger.down(await middle(grip))
      await finger.by(0, 62)
      // The one that is held is under the finger, the others around it.
      const held = page.locator('.channels li[aria-current]')
      await expect(held).toHaveCount(3)
      expect(await held.locator('span').allTextContents()).toEqual([names[1], names[4], names[5]])
      expect(Math.abs((await middle(held.nth(1))).y - finger.at.y)).toBeLessThan(4)
      await finger.up()
      await expect(told(page)).toContainText('Nouvel ordre enregistré')
      expect(await nine()).toEqual([0, 2, 3, 6, 1, 4, 5, 7, 8].map((at) => names[at]))
      await expect(bar(page)).toHaveCount(0)
      await undo(page).click()
      await expect.poll(nine).toEqual(names)

      await select(page, group, 1)
      await box(page, group, 2).click()
      // Clear of both edges, for the list not to go by.
      await section(page, group).locator('h2').evaluate((heading) => heading.scrollIntoView())
      await finger.down(await middle(line(page, group, 3).locator('.handle')))
      await finger.by(0, -58)
      await expect(held).toHaveCount(1)
      await finger.up()
      await expect(told(page)).toContainText('Nouvel ordre enregistré')
      // What is ticked was not touched, and stays so.
      await expect(count(page)).toHaveText('2 chaînes cochées')
      // Nor does a finger hide meanwhile: it is the bar that does.
      const { x, y } = await middle(line(page, group, 0).locator('b'))
      await finger.down({ x, y })
      await finger.by(-130, 0)
      await finger.up()
      expect(await act(page, 'asked')).toHaveLength(3)
    },
    900,
  )
})

test('those that were apart are written together only once their handle is moved', async ({ page }) => {
  await withList(page, async (finger) => {
    await select(page, 'France', 0)
    await box(page, 'France', 2).click()
    await finger.down(await middle(line(page, 'France', 2).locator('.handle')))
    await finger.by(0, 3, 2)
    await finger.up()
    expect(await act(page, 'asked')).toEqual([])
    await expect(count(page)).toHaveText('2 chaînes cochées')
    await finger.down(await middle(line(page, 'France', 2).locator('.handle')))
    await finger.by(0, -12)
    await finger.up()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    expect(await namesOf(page, 'France')).toEqual(['Gamma', 'Gamma', 'My cartoons'])
  })
})

test('what goes away meanwhile is not ticked any more, and what cannot be made leaves the rest ticked', async ({ page }) => {
  await withList(page, async () => {
    await select(page, 'France', 2)
    await box(page, 'Pays inconnu', 0).click()
    await box(page, 'Belgique').click()
    await act(page, 'hide', 'country/')
    await act(page, 'redraw')
    await expect(count(page)).toHaveText('1 chaîne et 1 groupe cochés')
    await act(page, 'end', 'gone')
    await does(page, 'Masquer').click()
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    await expect(count(page)).toHaveText('1 chaîne et 1 groupe cochés')
    // Twice at once is once.
    await act(page, 'end', 'made')
    await act(page, 'hold')
    await does(page, 'Masquer').click()
    await does(page, 'Masquer').click({ force: true })
    await act(page, 'goOn')
    await expect(told(page)).toContainText('1 chaîne et 1 groupe masqués')
    expect(await act(page, 'asked')).toHaveLength(2)
  })
})

test('all of it is done with the keyboard', async ({ page }) => {
  await withList(page, async () => {
    await line(page, 'France', 0).locator('.more').focus()
    await page.keyboard.press('Enter')
    await tabTo(page, 'Sélectionner plusieurs')
    await page.keyboard.press('Enter')
    await expect(box(page, 'France', 0)).toBeFocused()
    await page.keyboard.press('Tab')
    await page.keyboard.press('Tab')
    await page.keyboard.press('Space')
    await expect(box(page, 'France', 2)).toBeChecked()
    await tabTo(page, 'En tête')
    await page.keyboard.press('Enter')
    await expect(told(page)).toContainText('2 chaînes en tête de « France »')
    expect((await focused(page))!.name).toMatch(/^Actions sur /)
    await line(page, 'France', 1).locator('.more').focus()
    await page.keyboard.press('Enter')
    await tabTo(page, 'Sélectionner plusieurs')
    await page.keyboard.press('Enter')
    await tabTo(page, 'Masquer')
    await page.keyboard.press('Enter')
    await expect(told(page)).toContainText('1 chaîne masquée')
    expect((await focused(page))!.isSeen).toBe(true)
  })
})

test('what has the focus is never under the bar', async ({ page }) => {
  await withList(
    page,
    async () => {
      await select(page, 'Favoris', 0)
      for (let at = 0; at < 40; at++) {
        await page.keyboard.press('Tab')
        const [bottom, top] = await page.evaluate(() => [document.activeElement!, document.querySelector('.selection')!].map((its, at) => its.getBoundingClientRect()[at ? 'top' : 'bottom']))
        expect(bottom, `after ${at + 1}`).toBeLessThanOrEqual(top! + 1)
        expect((await focused(page))!.isSeen).toBe(true)
      }
    },
    300,
  )
})

test('a child hides several without being able to show them again', async ({ page }) => {
  await withList(page, async () => {
    await act(page, 'child')
    await act(page, 'redraw')
    await select(page, 'France', 2)
    await box(page, 'Pays inconnu').click()
    await does(page, 'Masquer').click()
    await expect(told(page)).toHaveText('1 chaîne et 1 groupe masqués')
    await select(page, 'France', 0)
    await does(page, 'En tête').click()
    await expect(undo(page)).toBeVisible()
  })
})

test('the selection fits a phone in every language', async ({ page }) => {
  test.setTimeout(120_000)
  await withList(page, async () => {
    for (const language of languages) {
      await act(page, 'show', language)
      await section(page, 'Evening').locator('.more').click()
      await sheet(page).locator('.menu button').last().click()
      await expect(page.locator('.selection')).toBeVisible()
      await expectToFit(page, `${language}, nothing in common`)
      await expectAccessible(page, `${language}, nothing in common`)
      await box(page, 'Evening').click()
      await page.locator('.channels section').nth(3).locator('li input').nth(1).click()
      await expect(page.locator('.selection button')).toHaveCount(5)
      await expectToFit(page, `${language}, one ticked`)
      await expectAccessible(page, `${language}, one ticked`)
      for (const at of [0, 4]) {
        await page.locator('.selection button').nth(at).click()
        await expectToFit(page, `${language}, sheet ${at}`)
        await expectAccessible(page, `${language}, sheet ${at}`)
        await page.keyboard.press('Escape')
      }
    }
  })
})
