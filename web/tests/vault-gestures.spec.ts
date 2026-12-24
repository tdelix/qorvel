import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

// The menus of the list on the vault that this browser keeps, with nothing between them and what is written.

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux', 'Fictive Trois'] }
const cabin = { name: 'Chalet', isPublished: true, channels: ['Fictive Quatre'] }

const withList = (page: Page, sources: { name: string; isPublished: boolean; channels?: string[] }[], use: (address: string, stop: () => Promise<void>) => Promise<void>) =>
  withBuiltPage('tests/vault', async (address, server) => {
    await openPage(page, address + screens.list)
    await act(page, 'join', { wrote: { tv: 1 }, sources })
    await act(page, 'openLists')
    await expect(namesOf(page, 'Belgique')).toContainText(['Fictive Une'])
    await use(address, () => server.stop())
  })
const section = (page: Page, group: string) => page.locator('.channels section', { has: page.getByRole('heading', { name: group, exact: true }) })
const namesOf = (page: Page, group: string) => section(page, group).locator('li b')
const told = (page: Page) => page.locator('.told')
const undo = (page: Page) => told(page).getByRole('button', { name: 'Annuler' }).click()
const pick = async (page: Page, group: string, name: string | null, entry: string) => {
  const its = section(page, group)
  await its.getByRole('button', { name: `Actions sur ${name ?? group}`, exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: entry }).click()
}
const type = async (page: Page, name: string) => {
  await page.getByRole('textbox').fill(name)
  await page.keyboard.press('Enter')
}
const bar = (page: Page) => page.getByRole('group', { name: 'Déplacer dans la liste' }).getByRole('button')

test('each gesture is on the list at once, and still there once the page is opened again; taken back, nothing of it is left', async ({ page }) => {
  test.setTimeout(90_000)
  await withList(page, [house, cabin], async (address) => {
    const reopen = async () => {
      await page.goto('about:blank')
      await openPage(page, address + screens.list)
      await expect(namesOf(page, 'Belgique').first()).toBeVisible()
    }
    const headings = page.locator('.channels h2')

    await pick(page, 'Belgique', 'Fictive Deux', 'Ajouter aux favoris')
    await expect(told(page)).toContainText('Ajouté aux favoris : Fictive Deux')
    await expect(namesOf(page, 'Favoris')).toHaveText(['Fictive Deux'])
    await pick(page, 'Belgique', 'Fictive Quatre', 'Ajouter aux favoris')
    await expect(namesOf(page, 'Favoris')).toHaveText(['Fictive Deux', 'Fictive Quatre'])
    await undo(page)
    await expect(namesOf(page, 'Favoris')).toHaveText(['Fictive Deux'])
    await pick(page, 'Favoris', 'Fictive Deux', 'Retirer des favoris')
    await expect(namesOf(page, 'Favoris')).toHaveCount(0)
    await undo(page)
    await expect(namesOf(page, 'Favoris')).toHaveText(['Fictive Deux'])

    await pick(page, 'Belgique', 'Fictive Une', 'Nouveau groupe avec cette chaîne')
    await type(page, 'Soir')
    await expect(namesOf(page, 'Soir')).toHaveText(['Fictive Une'])
    await pick(page, 'Belgique', 'Fictive Quatre', 'Ajouter à « Soir »')
    await expect(namesOf(page, 'Soir')).toHaveText(['Fictive Une', 'Fictive Quatre'])
    await pick(page, 'Soir', 'Fictive Une', 'Retirer du groupe')
    await expect(namesOf(page, 'Soir')).toHaveText(['Fictive Quatre'])
    await undo(page)
    await expect(namesOf(page, 'Soir')).toHaveText(['Fictive Une', 'Fictive Quatre'])
    await pick(page, 'Soir', null, 'Nouveau groupe')
    await type(page, 'Matin')
    await expect(headings).toHaveText(['Favoris', 'Soir', 'Matin', 'Belgique'])
    await pick(page, 'Matin', null, 'Déplacer dans la liste')
    await bar(page).nth(0).click()
    await bar(page).nth(2).click()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Soir', 'Belgique'])
    await pick(page, 'Soir', null, 'Renommer')
    await type(page, 'Nuit')
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Nuit', 'Belgique'])
    await pick(page, 'Nuit', null, 'Supprimer')
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Belgique'])
    await undo(page)
    await expect(namesOf(page, 'Nuit')).toHaveText(['Fictive Une', 'Fictive Quatre'])

    await pick(page, 'Belgique', 'Fictive Trois', 'Déplacer dans la liste')
    await bar(page).nth(0).click()
    await bar(page).nth(0).click()
    await bar(page).nth(2).click()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Une', 'Fictive Deux', 'Fictive Quatre'])
    await pick(page, 'Belgique', 'Fictive Quatre', 'Renommer')
    await type(page, 'La mienne')
    await expect(namesOf(page, 'Nuit')).toHaveText(['Fictive Une', 'La mienne'])
    await pick(page, 'Belgique', 'Fictive Une', 'Masquer Fictive Une')
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Deux', 'La mienne'])

    await reopen()
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Nuit', 'Belgique'])
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Deux', 'La mienne'])
    await pick(page, 'Belgique', 'La mienne', 'Renommer')
    await page.getByRole('dialog').getByRole('button', { name: 'Nom d’origine' }).click()
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Deux', 'Fictive Quatre'])
    await pick(page, 'Belgique', null, 'Masquer le pays')
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Nuit'])
    await undo(page)
    await expect(told(page)).toHaveText('Annulé')
    await reopen()
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Deux', 'Fictive Quatre'])
  })
})

test.describe('without the network', () => {
  test.use({ expectedProblem: /ERR_CONNECTION_REFUSED|ERR_INTERNET_DISCONNECTED/ })
  test('a gesture is made and taken back, and waits to be sent', async ({ page, context }) => {
    await withList(page, [house], async (_, stop) => {
      const before = await act(page, 'waiting')
      await stop()
      await context.setOffline(true)
      await pick(page, 'Belgique', 'Fictive Une', 'Masquer Fictive Une')
      await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Deux', 'Fictive Trois'])
      expect(await act(page, 'waiting')).toBe(before + 1)
      await undo(page)
      await expect(namesOf(page, 'Belgique')).toHaveText(house.channels)
      expect(await act(page, 'waiting')).toBe(before + 2)
    })
  })
})

test('a group that was deleted elsewhere is not brought back by what is done of it here', async ({ page }) => {
  await withList(page, [house], async () => {
    const make = async (name: string) => {
      await pick(page, 'Belgique', null, 'Nouveau groupe')
      await type(page, name)
      await expect(section(page, name)).toHaveCount(1)
    }
    const deleteElsewhere = async () => {
      const groups = (await act(page, 'groups')).filter(({ name }) => name !== null)
      await act(page, 'write', groups.map(({ record }) => ({ record, field: 'name', value: null })))
    }
    await make('Soir')
    await deleteElsewhere()
    await expect(section(page, 'Soir')).toHaveCount(1)
    const before = await act(page, 'waiting')
    await pick(page, 'Soir', null, 'Renommer')
    await type(page, 'Nuit')
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    // The list says why, and nothing was written.
    await expect(page.locator('.channels h2')).toHaveText(['Belgique'])
    expect(await act(page, 'waiting')).toBe(before)

    await make('Matin')
    await pick(page, 'Matin', null, 'Renommer')
    await type(page, 'Aube')
    await expect(section(page, 'Aube')).toHaveCount(1)
    await deleteElsewhere()
    await undo(page)
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    await expect(page.locator('.channels h2')).toHaveText(['Belgique'])
  })
})

test('nothing is written under a wrong clock, and it is said', async ({ page }) => {
  await withList(page, [house], async () => {
    await act(page, 'skew', 3_600_000)
    const before = await act(page, 'waiting')
    await pick(page, 'Belgique', 'Fictive Une', 'Masquer Fictive Une')
    await expect(told(page)).toHaveText('Rien n’a été modifié : la date et l’heure de cet appareil sont fausses.')
    await expect(namesOf(page, 'Belgique')).toHaveText(house.channels)
    expect(await act(page, 'waiting')).toBe(before)
  })
})

test('what was asked of the storage before a gesture does not bring back the list as it was', async ({ page }) => {
  test.setTimeout(60_000)
  // The storage never has the second list: it is asked for each time.
  await withList(page, [house, { name: 'Chalet', isPublished: true }], async () => {
    const asked = await act(page, 'asked')
    // Nor does a sending end meanwhile, which would have it read again.
    void act(page, 'openLists', 0, undefined, 3_000)
    await expect.poll(() => act(page, 'asked')).toBeGreaterThan(asked)
    await pick(page, 'Belgique', 'Fictive Une', 'Masquer Fictive Une')
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Deux', 'Fictive Trois'])
    // Looked at all along the time it takes to answer.
    const seen = await page.evaluate(
      () =>
        new Promise<boolean>((done) => {
          const start = performance.now()
          const look = () => {
            if ([...document.querySelectorAll('.channels li b')].some((name) => name.textContent === 'Fictive Une')) done(true)
            else if (performance.now() - start > 2_500) done(false)
            else requestAnimationFrame(look)
          }
          look()
        }),
    )
    expect(seen).toBe(false)
  })
})

test('a channel that is dragged, and one that is hidden with a finger, are written as from the menus', async ({ page }) => {
  await withList(page, [house], async () => {
    const grip = (await section(page, 'Belgique').locator('.handle').nth(2).boundingBox())!
    const [x, y] = [grip.x + grip.width / 2, grip.y + grip.height / 2]
    await page.mouse.move(x, y)
    await page.mouse.down()
    await page.mouse.move(x, y - 118, { steps: 6 })
    await page.mouse.up()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Une', 'Fictive Deux'])
    await undo(page)
    await expect(namesOf(page, 'Belgique')).toHaveText(house.channels)
    const line = (await section(page, 'Belgique').locator('li b').nth(1).boundingBox())!
    const finger = await page.context().newCDPSession(page)
    const touch = (type: 'touchStart' | 'touchMove' | 'touchEnd', left = 0) =>
      finger.send('Input.dispatchTouchEvent', { type, touchPoints: type === 'touchEnd' ? [] : [{ x: line.x + 150 - left, y: line.y + line.height / 2 }] })
    await touch('touchStart')
    for (let left = 10; left <= 130; left += 10) await touch('touchMove', left)
    await touch('touchEnd')
    await expect(told(page)).toContainText('Chaîne masquée : Fictive Deux')
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Une', 'Fictive Trois'])
  })
})
