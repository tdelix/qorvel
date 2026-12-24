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
  withBuiltPage(page, 'tests/vault', async (address, server) => {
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
  if (name && entry === `Masquer ${name}`) await page.getByRole('dialog').getByRole('button', { name: 'Masquer…' }).click()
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
    // No sending ends meanwhile, which would have the list read again: it would be gone from the screen as well.
    act(page, 'openLists', undefined, undefined, 60_000).catch(() => {})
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
    await expect(told(page)).toHaveText('Rien n’a été annulé : la liste a changé entre-temps.')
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

const several = (page: Page) => page.getByRole('group', { name: 'Sélectionner plusieurs' })
const tick = (page: Page, group: string, name: string) => section(page, group).getByRole('checkbox', { name, exact: true }).check()
const more = async (page: Page, entry: string) => {
  await several(page).getByRole('button', { name: 'Autres actions' }).click()
  await page.getByRole('dialog').getByRole('button', { name: entry }).click()
}

test('five channels of two sources are hidden in one gesture, and all come back in one', async ({ page }) => {
  const far = { name: 'Chalet', isPublished: true, channels: ['Fictive Quatre', 'Fictive Cinq', 'Fictive Six'] }
  const all = [...house.channels, ...far.channels]
  await withList(page, [house, far], async () => {
    const before = await act(page, 'waiting')
    await pick(page, 'Belgique', all[0]!, 'Sélectionner plusieurs')
    for (const name of all.slice(1, 5)) await tick(page, 'Belgique', name)
    await several(page).getByRole('button', { name: 'Masquer' }).click()
    await expect(told(page)).toContainText('5 chaînes masquées')
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Six'])
    expect(await act(page, 'waiting')).toBe(before + 1)
    await undo(page)
    await expect(told(page)).toHaveText('Annulé')
    await expect(namesOf(page, 'Belgique')).toHaveText(all)
    expect(await act(page, 'waiting')).toBe(before + 2)

    await pick(page, 'Belgique', 'Fictive Cinq', 'Sélectionner plusieurs')
    await tick(page, 'Belgique', 'Fictive Trois')
    await several(page).getByRole('button', { name: 'En tête' }).click()
    await expect(told(page)).toContainText('2 chaînes en tête de « Belgique »')
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Cinq', 'Fictive Une', 'Fictive Deux', 'Fictive Quatre', 'Fictive Six'])
    await undo(page)
    await expect(namesOf(page, 'Belgique')).toHaveText(all)
  })
})

test('what is added to the favourites, or to a group, comes last', async ({ page }) => {
  await withList(page, [house, cabin], async () => {
    await pick(page, 'Belgique', 'Fictive Trois', 'Ajouter aux favoris')
    await pick(page, 'Belgique', 'Fictive Quatre', 'Sélectionner plusieurs')
    await tick(page, 'Belgique', 'Fictive Deux')
    await more(page, 'Ajouter aux favoris')
    await expect(namesOf(page, 'Favoris')).toHaveText(['Fictive Trois', 'Fictive Deux', 'Fictive Quatre'])
    // One alone does as well, after those that were given a place.
    await pick(page, 'Belgique', 'Fictive Une', 'Ajouter aux favoris')
    await expect(namesOf(page, 'Favoris')).toHaveText(['Fictive Trois', 'Fictive Deux', 'Fictive Quatre', 'Fictive Une'])
    // One taken out has lost its place.
    await pick(page, 'Favoris', 'Fictive Trois', 'Retirer des favoris')
    await pick(page, 'Belgique', 'Fictive Trois', 'Ajouter aux favoris')
    await expect(namesOf(page, 'Favoris')).toHaveText(['Fictive Deux', 'Fictive Quatre', 'Fictive Une', 'Fictive Trois'])
  })
})

test('what another device changed since is left as it is when a gesture is taken back', async ({ page }) => {
  await withList(page, [house, cabin], async () => {
    const hidden = (name: number, isIn: boolean) => ({ record: 'hidden/viewer', element: `channel/s0/${name}`, isIn })
    await pick(page, 'Belgique', 'Fictive Une', 'Sélectionner plusieurs')
    await tick(page, 'Belgique', 'Fictive Deux')
    await tick(page, 'Belgique', 'Fictive Trois')
    await several(page).getByRole('button', { name: 'Masquer' }).click()
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Quatre'])
    // It showed the second again, then hid it.
    await act(page, 'write', [hidden(1, false)])
    await act(page, 'write', [hidden(1, true)])
    await undo(page)
    await expect(told(page)).toHaveText('Annulé, sauf ce qu’un autre appareil a modifié entre-temps.')
    await expect(namesOf(page, 'Belgique')).toHaveText(['Fictive Une', 'Fictive Trois', 'Fictive Quatre'])

    // A new group in which it put a channel is not deleted with it: from the menu of one channel, then for several.
    for (const isAlone of [true, false]) {
      const name = isAlone ? 'Soir' : 'Matin'
      if (isAlone) await pick(page, 'Belgique', 'Fictive Une', 'Nouveau groupe avec cette chaîne')
      else {
        await pick(page, 'Belgique', 'Fictive Une', 'Sélectionner plusieurs')
        await tick(page, 'Belgique', 'Fictive Trois')
        await several(page).getByRole('button', { name: 'Groupe…' }).click()
        await page.getByRole('dialog').getByRole('button', { name: 'Nouveau groupe…' }).click()
      }
      await type(page, name)
      await expect(namesOf(page, name)).toHaveCount(isAlone ? 1 : 2)
      await act(page, 'write', [{ record: (await act(page, 'groups')).find((group) => group.name === name)!.record, element: 'channel/s1/0', isIn: true }])
      await undo(page)
      await expect(told(page)).toHaveText('Annulé, sauf ce qu’un autre appareil a modifié entre-temps.')
      await expect(namesOf(page, name)).toHaveText(['Fictive Quatre'])
    }

    // All of it was changed: there is nothing left to take back.
    await pick(page, 'Belgique', 'Fictive Une', 'Renommer')
    await type(page, 'La mienne')
    await expect(told(page)).toContainText('Nouveau nom : La mienne')
    await act(page, 'write', [{ record: 'channel_meta/s0/0', field: 'name', value: 'La leur' }])
    const before = await act(page, 'waiting')
    await undo(page)
    await expect(told(page)).toHaveText('Rien n’a été annulé : la liste a changé entre-temps.')
    await expect(namesOf(page, 'Belgique').first()).toHaveText('La leur')
    expect(await act(page, 'waiting')).toBe(before)
  })
})

test('499 channels are done with in one go', async ({ page }) => {
  test.setTimeout(120_000)
  const names = Array.from({ length: 500 }, (_, at) => `Fictive Une ${at}`)
  await withList(page, [{ name: 'Maison', isPublished: true, channels: names }], async () => {
    /** How long after the touch it is told, the list having it, then on the screen; and in how many entries it leaves. */
    const timed = async (press: string, words: string) => {
      const before = await act(page, 'waiting')
      const millis = await page.evaluate(
        ([press, words]) =>
          new Promise<number>((done) => {
            const start = performance.now()
            ;[...document.querySelectorAll<HTMLElement>('dialog button, .selection button, .told button')].find((button) => button.textContent!.includes(press!))!.click()
            const look = () => (document.querySelector('.told')!.textContent!.includes(words!) ? requestAnimationFrame(() => setTimeout(() => done(performance.now() - start))) : requestAnimationFrame(look))
            look()
          }),
        [press, words],
      )
      console.log(`${words}: ${Math.round(millis)} ms, ${(await act(page, 'waiting')) - before} entries`)
      expect(millis).toBeLessThan(3_000)
    }
    const selectAll = async () => {
      await pick(page, 'Belgique', names[0]!, 'Sélectionner plusieurs')
      await more(page, 'Tout cocher dans « Belgique »')
      await section(page, 'Belgique').getByRole('checkbox', { name: names[0]!, exact: true }).uncheck()
      await expect(several(page).getByRole('status')).toHaveText('499 chaînes cochées')
    }
    await selectAll()
    await timed('Masquer', '499 chaînes masquées')
    await expect(namesOf(page, 'Belgique')).toHaveCount(1)
    await timed('Annuler', 'Annulé')
    await expect(section(page, 'Belgique').locator('li').first()).toHaveAttribute('aria-setsize', '500')

    await selectAll()
    await timed('En tête', '499 chaînes en tête')
    await expect(namesOf(page, 'Belgique').first()).toHaveText(names[1]!)
    await timed('Annuler', 'Annulé')

    await selectAll()
    await several(page).getByRole('button', { name: 'Autres actions' }).click()
    await timed('Ajouter aux favoris', '499 chaînes ajoutées aux favoris')
    await timed('Annuler', 'Annulé')
    await expect(section(page, 'Favoris')).toHaveCount(0)
  })
})
