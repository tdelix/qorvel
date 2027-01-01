import { expect, type Locator, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { bar, does, entries, group, line, lines, names, openGroup, pick, sheet, tick, titles, told, toGroups, undo } from './list/in-page.ts'
import type { Actions } from './list/page.tsx'
import { actOn, openPage } from './page-actions.ts'

// Several channels at once.

const act = actOn<Actions>()
const withList = (page: Page, use: () => Promise<void>, count = 0) =>
  withBuiltPage(page, 'tests/list', async (address) => {
    await openPage(page, address + screens.list)
    if (count) await act(page, 'many', count)
    else await act(page, 'small')
    // A line for each quality: the more of them.
    await act(page, 'change', 'layout/viewer', { group_variants: 0 })
    await act(page, 'show')
    await use()
  })
const box = (page: Page, name: string, at = 0) => line(page, name, at).getByRole('checkbox')
const all = (page: Page) => page.locator('.cap').getByRole('checkbox')
const whole = (page: Page, name: string) => group(page, name).getByRole('checkbox')
const count = (page: Page) => bar(page).getByRole('status')
const actions = (page: Page) => bar(page).locator('.does button').allTextContents()

test('the boxes are always there: the first one ticked brings what can be done, the last one unticked takes it away', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await expect(bar(page)).toHaveCount(0)
    await expect(box(page, 'My cartoons')).toHaveAccessibleName('Cocher My cartoons')
    await tick(page, 'My cartoons')
    await expect(count(page)).toHaveText('1 chaîne cochée')
    expect(await actions(page)).toEqual(['Masquer', 'Déplacer', 'Playlist', 'Favori'])
    // All of the line does now, and no menu comes in the way.
    await line(page, 'Gamma').locator('b').click()
    await expect(count(page)).toHaveText('2 chaînes cochées')
    await expect(sheet(page)).toHaveCount(0)
    await expect(all(page)).toBeChecked({ indeterminate: true })
    await line(page, 'Gamma').locator('b').click()
    await tick(page, 'My cartoons')
    await expect(bar(page)).toHaveCount(0)
    await line(page, 'My cartoons').locator('b').click()
    await expect(sheet(page)).toHaveAccessibleName('My cartoons')
    expect(await act(page, 'asked')).toEqual([])
  })
})

test('what is ticked stays so from one group to the next, and shows on the groups', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await tick(page, 'My cartoons')
    await toGroups(page)
    await expect(count(page)).toHaveText('1 chaîne cochée')
    await expect(whole(page, 'France')).toBeChecked({ indeterminate: true })
    await expect(whole(page, 'Belgique')).not.toBeChecked()
    // One that has no channel has nothing to tick.
    await expect(whole(page, 'Evening')).toHaveCount(0)
    await whole(page, 'Belgique').click()
    await expect(whole(page, 'Belgique')).toBeChecked()
    // Its channels are ticked, wherever they are seen.
    await expect(count(page)).toHaveText('4 chaînes cochées')
    await expect(whole(page, 'Favoris')).toBeChecked()
    await whole(page, 'France').click()
    await expect(whole(page, 'France')).toBeChecked()
    await openGroup(page, 'France')
    await expect(all(page)).toBeChecked()
    await page.getByText('Tout décocher', { exact: true }).click()
    await expect(count(page)).toHaveText('3 chaînes cochées')
    await expect(all(page)).toHaveAccessibleName('Tout cocher, 3')
    await bar(page).getByRole('button', { name: 'Tout décocher' }).click()
    await expect(bar(page)).toHaveCount(0)
    await expect(all(page)).toBeFocused()
  })
})

test('several are hidden at once, told once, and shown again at once, ticked as they were', async ({ page }) => {
  await withList(page, async () => {
    await whole(page, 'Pays inconnu').click()
    await openGroup(page, 'France')
    await tick(page, 'Gamma')
    await tick(page, 'My cartoons')
    await does(page, 'Masquer').click()
    await expect(told(page)).toContainText('1 pays et 2 chaînes masqués')
    await expect(bar(page)).toHaveCount(0)
    await expect(names(page)).toHaveText(['Gamma'])
    await expect(line(page, 'Gamma').locator('.open')).toBeFocused()
    expect(await act(page, 'asked')).toEqual([{ does: 'hide', many: ['channel/main/g1', 'channel/main/d'], groups: ['country/'] }])
    await toGroups(page)
    expect(await titles(page)).not.toContain('Pays inconnu')
    await undo(page).click()
    await expect(told(page)).toHaveText('Annulé')
    expect(await titles(page)).toContain('Pays inconnu')
    await expect(count(page)).toHaveText('3 chaînes cochées')
    await expect(whole(page, 'France')).toBeChecked({ indeterminate: true })
    expect(await act(page, 'asked')).toHaveLength(2)
  })
})

test('the way back is over the bar, and stays when others are ticked', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await tick(page, 'My cartoons')
    await does(page, 'Masquer').click()
    await tick(page, 'Gamma')
    await expect(undo(page)).toBeInViewport({ ratio: 1 })
    const [toast, foot] = [(await page.locator('.toast').boundingBox())!, (await bar(page).boundingBox())!]
    expect(toast.y + toast.height).toBeLessThanOrEqual(foot.y)
    // Those that were ticked since stay as they are.
    await undo(page).click()
    await expect(told(page)).toHaveText('Annulé')
    await expect(count(page)).toHaveText('1 chaîne cochée')
    await expect(box(page, 'Gamma')).toBeChecked()
  })
})

/** Counts what a thumb does. */
const counted = () => {
  let taps = 0
  return { tap: async (its: Locator) => (taps++, its.click()), taps: () => taps }
}

test('it takes no more touches than it has to', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    const top = counted()
    await top.tap(box(page, 'My cartoons'))
    await top.tap(does(page, 'Déplacer'))
    await top.tap(sheet(page).getByRole('button', { name: 'En tête' }))
    await expect(told(page)).toContainText('1 chaîne en tête de « France »')
    expect(top.taps()).toBe(3)
    expect((await names(page).allTextContents())[0]).toBe('My cartoons')

    const hide = counted()
    await hide.tap(box(page, 'Gamma'))
    await hide.tap(does(page, 'Masquer'))
    await expect(told(page)).toContainText('1 chaîne masquée')
    expect(hide.taps()).toBe(2)
    await toGroups(page)

    // All the channels of a group.
    const those = counted()
    await those.tap(whole(page, 'Belgique'))
    await those.tap(does(page, 'Masquer'))
    await expect(told(page)).toContainText('1 pays masqué')
    expect(those.taps()).toBe(2)
  })
})

test('channels go to an end of their group, or each in its own, and come back as they were', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'Belgique')
    const before = await names(page).allTextContents()
    expect(before).toEqual(['Alpha', 'Alpha', 'Beta Info'])
    await tick(page, 'Alpha')
    await does(page, 'Déplacer').click()
    await expect(sheet(page)).toHaveAccessibleName('1 chaîne')
    expect(await entries(page)).toEqual(['En têteBelgique', 'À la finBelgique', 'Avant une chaîne…', 'Après une chaîne…', 'Evening', 'Nouveau groupe…'])
    await pick(page, 'À la fin')
    await expect(told(page)).toContainText('1 chaîne à la fin de « Belgique »')
    await expect(names(page)).toHaveText(['Alpha', 'Beta Info', 'Alpha'])
    await undo(page).click()
    await expect(names(page)).toHaveText(before)
    await expect(count(page)).toHaveText('1 chaîne cochée')
    await bar(page).getByRole('button', { name: 'Tout décocher' }).click()

    await tick(page, 'Beta Info')
    await toGroups(page)
    await openGroup(page, 'France')
    await tick(page, 'My cartoons')
    await does(page, 'Déplacer').click()
    expect((await entries(page))[0]).toBe('En têteChacune dans son groupe')
    await pick(page, 'En tête')
    await expect(told(page)).toContainText('2 chaînes en tête, chacune dans son groupe')
    await expect(names(page)).toHaveText(['My cartoons', 'Gamma', 'Gamma'])
    await toGroups(page)
    await openGroup(page, 'Belgique')
    await expect(names(page)).toHaveText(['Beta Info', 'Alpha', 'Alpha'])
    // Both groups at once.
    await undo(page).click()
    await expect(names(page)).toHaveText(before)
    expect(await act(page, 'asked')).toHaveLength(4)
  })
})

test('channels go to a group and leave it, become favourites and are so no more', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await tick(page, 'Gamma', 0)
    await tick(page, 'My cartoons')
    await does(page, 'Déplacer').click()
    await pick(page, 'Evening')
    await expect(told(page)).toContainText('2 chaînes ajoutées à « Evening »')

    // One of the two is there already, and is not counted.
    await tick(page, 'Gamma', 0)
    await tick(page, 'Gamma', 1)
    await does(page, 'Déplacer').click()
    await pick(page, 'Evening')
    await expect(told(page)).toContainText('1 chaîne ajoutée à « Evening »')

    await tick(page, 'Gamma', 1)
    await does(page, 'Déplacer').click()
    await pick(page, 'Nouveau groupe…')
    await sheet(page).getByRole('button', { name: 'Enregistrer' }).click()
    await expect(told(page)).toContainText('Groupe « Mon groupe 1 » créé avec 1 chaîne')
    await toGroups(page)
    await openGroup(page, 'Evening')
    await expect(names(page)).toHaveCount(3)
    await tick(page, 'Gamma', 0)
    await tick(page, 'My cartoons')
    await does(page, 'Déplacer').click()
    await pick(page, 'Retirer du groupe personnel')
    await expect(told(page)).toContainText('2 chaînes retirées de « Evening »')
    await expect(names(page)).toHaveCount(1)
    await toGroups(page)

    await openGroup(page, 'Belgique')
    await page.locator('.cap label').click()
    expect(await actions(page)).toContain('Favori')
    await does(page, 'Favori').click()
    await expect(told(page)).toContainText('1 chaîne ajoutée aux favoris')
    await expect(page.locator('.lines').getByRole('img', { name: 'Favoris' })).toHaveCount(3)
    await page.locator('.cap label').click()
    await does(page, 'Plus favori').click()
    await expect(told(page)).toContainText('3 chaînes retirées des favoris')
    await expect(page.locator('.lines').getByRole('img', { name: 'Favoris' })).toHaveCount(0)
  })
})

test('what goes away meanwhile is not ticked any more, and what cannot be made leaves the rest ticked', async ({ page }) => {
  await withList(page, async () => {
    await whole(page, 'Pays inconnu').click()
    await openGroup(page, 'France')
    await tick(page, 'My cartoons')
    await act(page, 'hide', 'country/')
    await act(page, 'redraw')
    await expect(count(page)).toHaveText('1 chaîne cochée')
    await act(page, 'end', 'gone')
    await does(page, 'Masquer').click()
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    await expect(count(page)).toHaveText('1 chaîne cochée')
    // Twice at once is once.
    await act(page, 'end', 'made')
    await act(page, 'hold')
    await does(page, 'Masquer').click()
    await does(page, 'Masquer').click({ force: true })
    await act(page, 'goOn')
    await expect(told(page)).toContainText('1 chaîne masquée')
    expect(await act(page, 'asked')).toHaveLength(2)
  })
})

test('all of it is done with the keyboard', async ({ page }) => {
  await withList(page, async () => {
    await openGroup(page, 'France')
    await box(page, 'Gamma').focus()
    await page.keyboard.press('Space')
    // A line has its box and its eye alone to stop at.
    for (let at = 0; at < 4; at++) await page.keyboard.press('Tab')
    await expect(box(page, 'My cartoons')).toBeFocused()
    await page.keyboard.press('Space')
    await page.keyboard.press('Tab')
    await page.keyboard.press('Tab')
    await expect(bar(page).getByRole('button', { name: 'Tout entre (+1)' })).toBeFocused()
    await page.keyboard.press('Tab')
    await expect(bar(page).getByRole('button', { name: 'Tout décocher' })).toBeFocused()
    await page.keyboard.press('Tab')
    await page.keyboard.press('Tab')
    await expect(does(page, 'Déplacer')).toBeFocused()
    await page.keyboard.press('Enter')
    await expect(sheet(page).getByRole('button', { name: 'En tête' })).toBeFocused()
    await page.keyboard.press('Enter')
    await expect(told(page)).toContainText('2 chaînes en tête de « France »')
    expect((await focused(page))!.isSeen).toBe(true)
    await expect(page.locator('.lines :focus')).toHaveCount(1)
  })
})

test('what has the focus is never under the bar', async ({ page }) => {
  await withList(
    page,
    async () => {
      await openGroup(page, 'France')
      await lines(page).first().getByRole('checkbox').click()
      for (let at = 0; at < 40; at++) {
        await page.keyboard.press('Tab')
        const [bottom, top] = await page.evaluate(() => [document.activeElement!, document.querySelector('.selection')!].map((its, at) => its.getBoundingClientRect()[at ? 'top' : 'bottom']))
        expect(bottom, `after ${at + 1}`).toBeLessThanOrEqual(top! + 1)
        expect((await focused(page))!.isSeen).toBe(true)
      }
    },
    1_500,
  )
})

test('a child hides several without being able to show them again', async ({ page }) => {
  await withList(page, async () => {
    await act(page, 'child')
    await act(page, 'redraw')
    await openGroup(page, 'France')
    await tick(page, 'My cartoons')
    await does(page, 'Masquer').click()
    await expect(told(page)).toHaveText('1 chaîne masquée')
    await tick(page, 'Gamma')
    await does(page, 'Favori').click()
    await expect(undo(page)).toBeVisible()
  })
})

test('the selection fits a phone in every language', async ({ page }) => {
  test.setTimeout(150_000)
  await withList(page, async () => {
    for (const language of languages) {
      await act(page, 'show', language)
      await page.locator('.groups li').nth(0).getByRole('link').click()
      await lines(page).first().getByRole('checkbox').click()
      await expect(bar(page)).toBeVisible()
      await expectToFit(page, `${language}, one ticked`)
      await expectAccessible(page, `${language}, one ticked`)
      await bar(page).locator('.does button').nth(1).click()
      await expectToFit(page, `${language}, where to`)
      await expectAccessible(page, `${language}, where to`)
      await page.keyboard.press('Escape')
      await bar(page).locator('p button').click()
      await page.goBack()
    }
  })
})
