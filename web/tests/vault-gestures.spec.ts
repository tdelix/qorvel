import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { screens, test } from './checks.ts'
import { bar as selection, does, group, lines, names as shown, namesOf, openLine, openMenu, pick as choose, sheet, tick as tickLine, told, undo as undoing } from './list/in-page.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

// The menus of the list on the vault that this browser keeps, with nothing between them and what is written.

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux', 'Fictive Trois'] }
const cabin = { name: 'Chalet', isPublished: true, channels: ['Fictive Quatre'] }

const withList = (page: Page, sources: { name: string; isPublished: boolean; channels?: string[] }[], use: (address: string, stop: () => Promise<void>) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address, server) => {
    // With the room for the groups beside the channels.
    await page.setViewportSize({ width: 1280, height: 800 })
    await openPage(page, address + screens.list)
    await act(page, 'join', { wrote: { tv: 1 }, sources })
    await act(page, 'openLists')
    await expect(await namesOf(page, 'Belgique')).toContainText(['Fictive Une'])
    await use(address, () => server.stop())
  })
const undo = (page: Page) => undoing(page).click()
/** From the menu of a channel of that group, or from its own. */
const pick = async (page: Page, group: string, name: string | null, entry: string) => {
  await namesOf(page, group)
  await (name === null ? openMenu(page) : openLine(page, name))
  await choose(page, entry)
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
      await expect((await namesOf(page, 'Belgique')).first()).toBeVisible()
    }
    const headings = page.locator('.groups li b')

    await pick(page, 'Belgique', 'Fictive Deux', 'Ajouter aux favoris')
    await expect(told(page)).toContainText('Ajouté aux favoris : Fictive Deux')
    await expect(await namesOf(page, 'Favoris')).toHaveText(['Fictive Deux'])
    await pick(page, 'Belgique', 'Fictive Quatre', 'Ajouter aux favoris')
    await expect(await namesOf(page, 'Favoris')).toHaveText(['Fictive Deux', 'Fictive Quatre'])
    await undo(page)
    await expect(await namesOf(page, 'Favoris')).toHaveText(['Fictive Deux'])
    await pick(page, 'Favoris', 'Fictive Deux', 'Retirer des favoris')
    await expect(group(page, 'Favoris')).toHaveCount(0)
    await undo(page)
    await expect(await namesOf(page, 'Favoris')).toHaveText(['Fictive Deux'])

    await pick(page, 'Belgique', 'Fictive Une', 'Nouveau groupe avec cette chaîne')
    await type(page, 'Soir')
    await expect(await namesOf(page, 'Soir')).toHaveText(['Fictive Une'])
    await pick(page, 'Belgique', 'Fictive Quatre', 'Ajouter à « Soir »')
    await expect(await namesOf(page, 'Soir')).toHaveText(['Fictive Une', 'Fictive Quatre'])
    await pick(page, 'Soir', 'Fictive Une', 'Retirer du groupe')
    await expect(await namesOf(page, 'Soir')).toHaveText(['Fictive Quatre'])
    await undo(page)
    await expect(await namesOf(page, 'Soir')).toHaveText(['Fictive Une', 'Fictive Quatre'])
    await pick(page, 'Soir', null, 'Nouveau groupe')
    await type(page, 'Matin')
    await expect(headings).toHaveText(['Favoris', 'Soir', 'Matin', 'Belgique'])
    await pick(page, 'Matin', null, 'Déplacer dans la liste')
    await bar(page).nth(0).click()
    await bar(page).filter({ hasText: 'Valider' }).click()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Soir', 'Belgique'])
    await pick(page, 'Soir', null, 'Renommer')
    await type(page, 'Nuit')
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Nuit', 'Belgique'])
    await pick(page, 'Nuit', null, 'Supprimer')
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Belgique'])
    await undo(page)
    await expect(await namesOf(page, 'Nuit')).toHaveText(['Fictive Une', 'Fictive Quatre'])

    await pick(page, 'Belgique', 'Fictive Trois', 'Déplacer dans la liste')
    await choose(page, 'En tête')
    await expect(told(page)).toContainText('1 chaîne en tête de « Belgique »')
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Une', 'Fictive Deux', 'Fictive Quatre'])
    await pick(page, 'Belgique', 'Fictive Quatre', 'Renommer')
    await type(page, 'La mienne')
    await expect(await namesOf(page, 'Nuit')).toHaveText(['Fictive Une', 'La mienne'])
    await pick(page, 'Belgique', 'Fictive Une', 'Masquer Fictive Une')
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Deux', 'La mienne'])

    await reopen()
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Nuit', 'Belgique'])
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Deux', 'La mienne'])
    await pick(page, 'Belgique', 'La mienne', 'Renommer')
    await sheet(page).getByRole('button', { name: 'Nom d’origine' }).click()
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Deux', 'Fictive Quatre'])
    await pick(page, 'Belgique', null, 'Masquer le pays')
    await expect(headings).toHaveText(['Favoris', 'Matin', 'Nuit'])
    await undo(page)
    await expect(told(page)).toHaveText('Annulé')
    await reopen()
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Deux', 'Fictive Quatre'])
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
      await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Deux', 'Fictive Trois'])
      expect(await act(page, 'waiting')).toBe(before + 1)
      await undo(page)
      await expect(await namesOf(page, 'Belgique')).toHaveText(house.channels)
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
      await expect(group(page, name)).toHaveCount(1)
    }
    const deleteElsewhere = async () => {
      const groups = (await act(page, 'groups')).filter(({ name }) => name !== null)
      await act(page, 'write', groups.map(({ record }) => ({ record, field: 'name', value: null })))
    }
    await make('Soir')
    await deleteElsewhere()
    await expect(group(page, 'Soir')).toHaveCount(1)
    const before = await act(page, 'waiting')
    await pick(page, 'Soir', null, 'Renommer')
    await type(page, 'Nuit')
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    // The list says why, and nothing was written.
    await expect(page.locator('.groups li b')).toHaveText(['Belgique'])
    expect(await act(page, 'waiting')).toBe(before)

    await make('Matin')
    await pick(page, 'Matin', null, 'Renommer')
    await type(page, 'Aube')
    await expect(group(page, 'Aube')).toHaveCount(1)
    await deleteElsewhere()
    await undo(page)
    await expect(told(page)).toHaveText('Rien n’a été annulé : la liste a changé entre-temps.')
    await expect(page.locator('.groups li b')).toHaveText(['Belgique'])
  })
})

test('nothing is written under a wrong clock, and it is said', async ({ page }) => {
  await withList(page, [house], async () => {
    await act(page, 'skew', 3_600_000)
    const before = await act(page, 'waiting')
    await pick(page, 'Belgique', 'Fictive Une', 'Masquer Fictive Une')
    await expect(told(page)).toHaveText('Rien n’a été modifié : la date et l’heure de cet appareil sont fausses.')
    await expect(await namesOf(page, 'Belgique')).toHaveText(house.channels)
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
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Deux', 'Fictive Trois'])
    // Looked at all along the time it takes to answer.
    const seen = await page.evaluate(
      () =>
        new Promise<boolean>((done) => {
          const start = performance.now()
          const look = () => {
            if ([...document.querySelectorAll('.lines li b')].some((name) => name.textContent === 'Fictive Une')) done(true)
            else if (performance.now() - start > 2_500) done(false)
            else requestAnimationFrame(look)
          }
          look()
        }),
    )
    expect(seen).toBe(false)
  })
})

const tick = async (page: Page, group: string, ...all: string[]) => {
  await namesOf(page, group)
  for (const name of all) await tickLine(page, name)
}

test('five channels of two sources are hidden in one gesture, and all come back in one', async ({ page }) => {
  const far = { name: 'Chalet', isPublished: true, channels: ['Fictive Quatre', 'Fictive Cinq', 'Fictive Six'] }
  const all = [...house.channels, ...far.channels]
  await withList(page, [house, far], async () => {
    const before = await act(page, 'waiting')
    await tick(page, 'Belgique', ...all.slice(0, 5))
    await does(page, 'Masquer').click()
    await expect(told(page)).toContainText('5 chaînes masquées')
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Six'])
    expect(await act(page, 'waiting')).toBe(before + 1)
    await undo(page)
    await expect(told(page)).toHaveText('Annulé')
    await expect(await namesOf(page, 'Belgique')).toHaveText(all)
    expect(await act(page, 'waiting')).toBe(before + 2)
    // Those that came back are ticked again.
    await expect(selection(page).getByRole('status')).toHaveText('5 chaînes cochées')
    await selection(page).getByRole('button', { name: 'Tout décocher' }).click()

    await tick(page, 'Belgique', 'Fictive Cinq', 'Fictive Trois')
    await does(page, 'Déplacer').click()
    await choose(page, 'En tête')
    await expect(told(page)).toContainText('2 chaînes en tête de « Belgique »')
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Trois', 'Fictive Cinq', 'Fictive Une', 'Fictive Deux', 'Fictive Quatre', 'Fictive Six'])
    await undo(page)
    await expect(await namesOf(page, 'Belgique')).toHaveText(all)
  })
})

test('what is added to the favourites, or to a group, comes last', async ({ page }) => {
  await withList(page, [house, cabin], async () => {
    await pick(page, 'Belgique', 'Fictive Trois', 'Ajouter aux favoris')
    await tick(page, 'Belgique', 'Fictive Quatre', 'Fictive Deux')
    await does(page, 'Favori').click()
    await expect(await namesOf(page, 'Favoris')).toHaveText(['Fictive Trois', 'Fictive Deux', 'Fictive Quatre'])
    // One alone does as well, after those that were given a place.
    await pick(page, 'Belgique', 'Fictive Une', 'Ajouter aux favoris')
    await expect(await namesOf(page, 'Favoris')).toHaveText(['Fictive Trois', 'Fictive Deux', 'Fictive Quatre', 'Fictive Une'])
    // One taken out has lost its place.
    await pick(page, 'Favoris', 'Fictive Trois', 'Retirer des favoris')
    await pick(page, 'Belgique', 'Fictive Trois', 'Ajouter aux favoris')
    await expect(await namesOf(page, 'Favoris')).toHaveText(['Fictive Deux', 'Fictive Quatre', 'Fictive Une', 'Fictive Trois'])
  })
})

test('what another device changed since is left as it is when a gesture is taken back', async ({ page }) => {
  await withList(page, [house, cabin], async () => {
    const hidden = (name: number, isIn: boolean) => ({ record: 'hidden/viewer', element: `channel/s0/${name}`, isIn })
    await tick(page, 'Belgique', 'Fictive Une', 'Fictive Deux', 'Fictive Trois')
    await does(page, 'Masquer').click()
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Quatre'])
    // It showed the second again, then hid it.
    await act(page, 'write', [hidden(1, false)])
    await act(page, 'write', [hidden(1, true)])
    await undo(page)
    await expect(told(page)).toHaveText('Annulé, sauf ce qu’un autre appareil a modifié entre-temps.')
    await expect(await namesOf(page, 'Belgique')).toHaveText(['Fictive Une', 'Fictive Trois', 'Fictive Quatre'])
    await selection(page).getByRole('button', { name: 'Tout décocher' }).click()

    // A new group in which it put a channel is not deleted with it: from the menu of one channel, then for several.
    for (const isAlone of [true, false]) {
      const name = isAlone ? 'Soir' : 'Matin'
      if (isAlone) await pick(page, 'Belgique', 'Fictive Une', 'Nouveau groupe avec cette chaîne')
      else {
        await tick(page, 'Belgique', 'Fictive Une', 'Fictive Trois')
        await does(page, 'Déplacer').click()
        await choose(page, 'Nouveau groupe…')
      }
      await type(page, name)
      await expect(await namesOf(page, name)).toHaveCount(isAlone ? 1 : 2)
      await act(page, 'write', [{ record: (await act(page, 'groups')).find((group) => group.name === name)!.record, element: 'channel/s1/0', isIn: true }])
      await undo(page)
      await expect(told(page)).toHaveText('Annulé, sauf ce qu’un autre appareil a modifié entre-temps.')
      await expect(await namesOf(page, name)).toHaveText(['Fictive Quatre'])
    }

    await selection(page).getByRole('button', { name: 'Tout décocher' }).click()
    // All of it was changed: there is nothing left to take back.
    await pick(page, 'Belgique', 'Fictive Une', 'Renommer')
    await type(page, 'La mienne')
    await expect(told(page)).toContainText('Nouveau nom : La mienne')
    await act(page, 'write', [{ record: 'channel_meta/s0/0', field: 'name', value: 'La leur' }])
    const before = await act(page, 'waiting')
    await undo(page)
    await expect(told(page)).toHaveText('Rien n’a été annulé : la liste a changé entre-temps.')
    await expect((await namesOf(page, 'Belgique')).first()).toHaveText('La leur')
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
    /** All of them but the first. */
    const selectAll = async () => {
      if (await selection(page).count()) await selection(page).getByRole('button', { name: 'Tout décocher' }).click()
      await page.locator('.cap label').click()
      await tickLine(page, names[0]!)
      await expect(selection(page).getByRole('status')).toHaveText('499 chaînes cochées')
    }
    await selectAll()
    await timed('Masquer', '499 chaînes masquées')
    await expect(shown(page)).toHaveCount(1)
    await timed('Annuler', 'Annulé')
    await expect(lines(page).first()).toHaveAttribute('aria-setsize', '500')

    await selectAll()
    await does(page, 'Déplacer').click()
    await timed('En tête', '499 chaînes en tête')
    await expect(shown(page).first()).toHaveText(names[1]!)
    await timed('Annuler', 'Annulé')

    await selectAll()
    await timed('Favori', '499 chaînes ajoutées aux favoris')
    await timed('Annuler', 'Annulé')
    await expect(group(page, 'Favoris')).toHaveCount(0)
  })
})
