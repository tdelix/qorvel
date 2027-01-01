import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { Finger, middle } from './finger.ts'
import { names as shown, openGroup, openLine, openMenu } from './list/in-page.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux', 'Fictive Trois'] }
const cabin = { name: 'Chalet', isPublished: true, channels: ['Fictive Quatre'] }

const main = (page: Page) => page.getByRole('main')
const sheet = (page: Page) => page.getByRole('dialog')
const told = (page: Page) => page.locator('.told')
const undo = (page: Page) => told(page).getByRole('button', { name: 'Annuler' }).click()
const section = (page: Page, name: string) => page.locator('.channels section', { has: page.getByRole('heading', { name, exact: true }) })
const headings = (page: Page) => page.locator('.channels h2')
const names = (page: Page, playlist: string) => section(page, playlist).locator('li b')
/** As they are numbered there. */
const from = (first: number, ...channels: string[]) => channels.map((name, at) => `${first + at} · ${name}`)
const entries = (page: Page) => sheet(page).locator('.menu button')
const open = (page: Page, group: string, name: string | null = null) => section(page, group).getByRole('button', { name: `Actions sur ${name ?? group}`, exact: true }).click()
const pick = async (page: Page, group: string, name: string | null, entry: string) => {
  await open(page, group, name)
  await sheet(page).getByRole('button', { name: entry }).click()
}
const type = async (page: Page, typed: string) => {
  await page.getByRole('textbox').fill(typed)
  await page.keyboard.press('Enter')
}
/** In the list, which is gone to from the bar at the foot. */
const toList = async (page: Page) => {
  await page.getByRole('navigation').getByRole('link', { name: 'Liste' }).click()
  await openGroup(page, 'Belgique')
}
const ask = async (page: Page, channel: string) => {
  await openLine(page, channel)
  await sheet(page).getByRole('button', { name: 'Ajouter à une playlist…' }).click()
}
const arrows = (page: Page) => page.getByRole('group', { name: 'Déplacer dans la liste' }).getByRole('button')

const withVault = (page: Page, use: (address: string) => Promise<void>, sources = [house, cabin]) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, `${address}${screens.list}/country/BE`)
    await act(page, 'join', { wrote: { tv: 1 }, sources })
    await act(page, 'openLists')
    await expect(shown(page)).toHaveCount(sources.flatMap(({ channels }) => channels).length)
    await use(address)
  })
/** As a first visit would: what was written since is read. */
const visit = async (page: Page, address: string, screen: string) => {
  await page.goto('about:blank')
  await openPage(page, address + screen)
}
const make = async (page: Page, name: string, channels: string[]) => {
  await toList(page)
  for (const [at, channel] of channels.entries()) {
    await ask(page, channel)
    await sheet(page).getByRole('button', { name: at === 0 ? 'Nouvelle playlist' : name, exact: true }).click()
    if (at === 0) await type(page, name)
    await expect(told(page)).toContainText(at === 0 ? name : channel)
  }
}
const goToPlaylists = async (page: Page) => {
  await page.getByRole('navigation').getByRole('link', { name: 'Gérer' }).click()
  await main(page).getByRole('link', { name: 'Playlists' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Playlists')
}

test('a playlist is made, filled, ordered and numbered here, and is still so once the page is opened again', async ({ page }) => {
  test.setTimeout(90_000)
  await withVault(page, async (address) => {
    await goToPlaylists(page)
    await expect(main(page)).toContainText('Aucune playlist')
    await main(page).getByRole('button', { name: 'Nouvelle playlist' }).click()
    await expect(page.getByRole('textbox')).toHaveValue('Playlist 1')
    await type(page, '  Match  du soir ')
    await expect(told(page)).toContainText('Playlist créée : Match du soir')
    await expect(section(page, 'Match du soir')).toContainText('Aucune chaîne dans cette playlist')

    await toList(page)
    for (const channel of ['Fictive Deux', 'Fictive Quatre', 'Fictive Une']) {
      await ask(page, channel)
      await sheet(page).getByRole('button', { name: 'Match du soir' }).click()
      await expect(told(page)).toContainText(`Ajouté à « Match du soir » : ${channel}`)
    }
    await ask(page, 'Fictive Une')
    await expect(entries(page)).toHaveText(['Match du soir · déjà dedans', 'Nouvelle playlist'])
    await entries(page).first().click({ force: true })
    await expect(sheet(page)).toBeVisible()
    await entries(page).last().click()
    await expect(page.getByRole('textbox')).toHaveValue('Playlist 1')
    await type(page, 'MATCH DU SOIR')
    await expect(sheet(page)).toContainText('Une autre playlist porte déjà ce nom.')
    await type(page, 'Matin')
    await expect(told(page)).toContainText('Playlist créée : Matin')

    await goToPlaylists(page)
    await expect(headings(page)).toHaveText(['Match du soir', 'Matin'])
    await expect(names(page, 'Match du soir')).toHaveText(from(1, 'Fictive Deux', 'Fictive Quatre', 'Fictive Une'))
    await expect(names(page, 'Matin')).toHaveText(from(1, 'Fictive Une'))

    await pick(page, 'Match du soir', 'Fictive Une', 'Déplacer dans la playlist')
    await arrows(page).nth(0).click()
    await arrows(page).nth(0).click()
    await arrows(page).filter({ hasText: 'Valider' }).click()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await expect(names(page, 'Match du soir')).toHaveText(from(1, 'Fictive Une', 'Fictive Deux', 'Fictive Quatre'))
    await undo(page)
    await expect(names(page, 'Match du soir')).toHaveText(from(1, 'Fictive Deux', 'Fictive Quatre', 'Fictive Une'))

    await pick(page, 'Match du soir', null, 'Premier numéro : 1')
    await type(page, '0')
    await expect(sheet(page)).toContainText('Tapez un numéro, à partir de 1.')
    await type(page, '100')
    await expect(told(page)).toContainText('Numérotation à partir de 100')
    await expect(section(page, 'Match du soir').locator('li').first()).toContainText('100')
    await pick(page, 'Match du soir', null, 'Renommer la playlist')
    await type(page, 'Nuit')
    await expect(told(page)).toContainText('Playlist renommée : Nuit')
    await pick(page, 'Nuit', 'Fictive Quatre', 'Retirer de la playlist')
    await expect(told(page)).toContainText('Retiré de « Nuit » : Fictive Quatre')
    await expect(names(page, 'Nuit')).toHaveText(from(100, 'Fictive Deux', 'Fictive Une'))
    await pick(page, 'Nuit', null, 'Déplacer la playlist')
    await arrows(page).nth(1).click()
    await arrows(page).filter({ hasText: 'Valider' }).click()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await expect(headings(page)).toHaveText(['Matin', 'Nuit'])

    await pick(page, 'Matin', null, 'Supprimer la playlist')
    await expect(told(page)).toContainText('Playlist supprimée : Matin')
    await expect(headings(page)).toHaveText(['Nuit'])
    await undo(page)
    await expect(headings(page)).toHaveText(['Matin', 'Nuit'])
    await expect(names(page, 'Matin')).toHaveText(from(1, 'Fictive Une'))

    await visit(page, address, screens.playlists)
    await expect(headings(page)).toHaveText(['Matin', 'Nuit'])
    await expect(names(page, 'Nuit')).toHaveText(from(100, 'Fictive Deux', 'Fictive Une'))
    await expect(section(page, 'Nuit').locator('li').first()).toContainText('100')
  })
})

test('the menu of a group makes one that is empty', async ({ page }) => {
  await withVault(page, async () => {
    await openMenu(page)
    await sheet(page).getByRole('button', { name: 'Nouvelle playlist' }).click()
    await expect(page.getByRole('textbox')).toHaveValue('Playlist 1')
    await type(page, 'Soir')
    await expect(told(page)).toContainText('Playlist créée : Soir')
    await expect(page.locator('main :focus')).toHaveCount(1)
    await goToPlaylists(page)
    await expect(headings(page)).toHaveText(['Soir'])
    await expect(section(page, 'Soir')).toContainText('Aucune chaîne dans cette playlist')
  })
})

test('a channel is dragged to its place, and the focus stays where a gesture was made', async ({ page }) => {
  await withVault(page, async () => {
    await make(page, 'Soir', house.channels)
    await goToPlaylists(page)
    const finger = new Finger(page, await page.context().newCDPSession(page))
    await finger.down(await middle(section(page, 'Soir').locator('.handle').nth(2)))
    await finger.by(0, -118)
    await finger.up()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await expect(names(page, 'Soir')).toHaveText(from(1, 'Fictive Trois', 'Fictive Une', 'Fictive Deux'))

    const menu = section(page, 'Soir').getByRole('button', { name: 'Actions sur Fictive Une' })
    await menu.focus()
    await page.keyboard.press('Enter')
    await expect(entries(page).first()).toBeFocused()
    await page.keyboard.press('Enter')
    await expect(names(page, 'Soir')).toHaveText(from(1, 'Fictive Trois', 'Fictive Deux'))
    await expect(section(page, 'Soir').getByRole('button', { name: 'Actions sur Fictive Deux' })).toBeFocused()
    expect(await focused(page)).toMatchObject({ isSeen: true })
    // The last one goes: what makes another is what is left.
    await pick(page, 'Soir', null, 'Supprimer la playlist')
    await expect(headings(page)).toHaveCount(0)
    await expect(main(page).getByRole('button', { name: 'Nouvelle playlist' })).toBeFocused()
  })
})

test('a channel that its provider dropped keeps its place, and can be taken out', async ({ page }) => {
  await withVault(page, async (address) => {
    await make(page, 'Soir', ['Fictive Une'])
    await act(page, 'write', [
      { record: 'playlist/viewer/tv', field: 'name', value: 'De la TV' },
      { record: 'playlist/viewer/tv', field: 'first_number', value: 5 },
      { record: 'playlist/viewer/tv', element: 'channel/s0/gone', isIn: true },
    ])
    await visit(page, address, screens.playlists)
    await expect(headings(page)).toHaveCount(2)
    const its = section(page, 'De la TV').locator('li')
    await expect(its).toContainText('Chaîne sans nom')
    await expect(its).toContainText('Plus chez son fournisseur')
    await pick(page, 'De la TV', 'Chaîne sans nom', 'Retirer de la playlist')
    await expect(its).toHaveCount(0)
  })
})

test('a child sees its playlists, and changes none', async ({ page }) => {
  await withVault(page, async (address) => {
    await make(page, 'Soir', ['Fictive Une', 'Fictive Deux'])
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await visit(page, address, screens.playlists)
    await expect(names(page, 'Soir')).toHaveText(from(1, 'Fictive Une', 'Fictive Deux'))
    await expect(main(page)).toContainText('donnez un code PIN')
    await expect(main(page).getByRole('button', { name: /Nouvelle playlist|Actions sur/ })).toHaveCount(0)
    await expect(page.locator('.handle')).toHaveCount(0)
    await expectAccessible(page, 'a child')
    await visit(page, address, `${screens.list}/country/BE`)
    await openLine(page, 'Fictive Trois')
    await expect(entries(page).first()).toBeVisible()
    await expect(sheet(page).getByRole('button', { name: 'Ajouter à une playlist…' })).toHaveCount(0)
  })
})

test('a playlist that was deleted elsewhere is not brought back by what is done of it here', async ({ page }) => {
  await withVault(page, async (address) => {
    await act(page, 'write', [{ record: 'playlist/viewer/tv', field: 'name', value: 'De la TV' }])
    await visit(page, address, screens.playlists)
    await expect(headings(page)).toHaveText(['De la TV'])
    await act(page, 'write', [{ record: 'playlist/viewer/tv', field: 'name', value: null }])
    const before = await act(page, 'waiting')
    await pick(page, 'De la TV', null, 'Renommer la playlist')
    await type(page, 'Soir')
    await expect(told(page)).toContainText('Rien n’a été modifié')
    await expect(headings(page)).toHaveCount(0)
    expect(await act(page, 'waiting')).toBe(before)
  })
})

test('a new playlist in which another device put a channel stays with that one when the making of it is taken back', async ({ page }) => {
  await withVault(page, async () => {
    await make(page, 'Soir', ['Fictive Une'])
    await act(page, 'write', [{ record: await act(page, 'playlistNamed', 'Soir'), element: 'channel/s1/0', isIn: true }])
    await undo(page)
    await expect(told(page)).toHaveText('Annulé, sauf ce qu’un autre appareil a modifié entre-temps.')
    await goToPlaylists(page)
    await expect(names(page, 'Soir')).toHaveText(from(1, 'Fictive Quatre'))
  })
})

test('the playlists, their menus and what is asked fit a phone in every language', async ({ page }) => {
  test.setTimeout(120_000)
  await withVault(page, async (address) => {
    await make(page, 'Soir', ['Fictive Une', 'Fictive Quatre'])
    for (const language of languages) {
      await choose(page, 'language', language)
      await visit(page, address, screens.playlists)
      await expect(names(page, 'Soir')).toHaveCount(2)
      const seen = async (what: string) => {
        await expectToFit(page, `${language}, ${what}`)
        await expectAccessible(page, `${language}, ${what}`)
      }
      await seen('the playlists')
      await section(page, 'Soir').locator('.heading .more').click()
      await seen('the menu of a playlist')
      await entries(page).nth(1).click()
      await type(page, '')
      await seen('a first number')
      await page.keyboard.press('Escape')
      await section(page, 'Soir').locator('li .more').first().click()
      await entries(page).last().click()
      await expect(page.locator('.move')).toBeVisible()
      await seen('a move')
      await page.keyboard.press('Escape')
    }
  })
})

for (const theme of ['dark', 'light'] as const) {
  test(`the playlists look as validated, ${theme}`, async ({ page }) => {
    await withVault(page, async (address) => {
      await make(page, 'Match du soir', ['Fictive Une', 'Fictive Quatre', 'Fictive Deux'])
      await act(page, 'write', [
        { record: 'playlist/viewer/tv', field: 'name', value: 'Matin' },
        { record: 'playlist/viewer/tv', element: 'channel/s0/gone', isIn: true },
      ])
      await choose(page, 'theme', theme)
      await visit(page, address, screens.playlists)
      await expect(headings(page)).toHaveCount(2)
      await page.evaluate(() => document.fonts.ready)
      await expect(page).toHaveScreenshot(`vault-playlists-${theme}.png`)
      await expectAccessible(page, theme)
    })
  })
}
