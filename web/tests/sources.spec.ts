import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectReached, expectToFit, focused, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

// One source of the vault: what is told of it, what may be changed, and its end. Fictive hosts and accounts only.

test.use({ locale: 'fr-BE', timezoneId: 'Europe/Brussels' })

const act = actOn<Actions>()
const [host, user, password] = ['fournisseur.example', 'compte-fictif', 'secret-fictif']
const secrets = [user, password, 'carte-fictive', '00:1A:79:00:00:00']
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Fictive Deux', 'Fictive Trois'], access: `XTREAM/https/${host}/%2Ftv/${user}/${password}`, offset: -90 }
const list = { name: 'Liste', isPublished: true, channels: ['Fictive Quatre'], access: `M3U/http/listes.example//http:%2F%2Flistes.example%2F${user}%2F${password}.m3u` }
const portal = { name: 'Portail', isPublished: false, access: `STALKER/http/portail.example/%2Fportal.php/00:1A:79:00:00:00/carte-fictive` }
const file = { name: 'Dossier', isPublished: true, channels: ['Fictive Cinq'], file: true }
const lost = { name: 'Sans adresse', isPublished: false }
const everything = [house, list, portal, file, lost]

const main = (page: Page) => page.getByRole('main')
const heading = (page: Page) => page.getByRole('heading', { level: 1 })
const field = (page: Page, name: string) => page.getByLabel(name, { exact: true })
const sheet = (page: Page) => page.getByRole('dialog')
const told = (page: Page) => page.locator('.told')
const save = (page: Page) => page.getByRole('button', { name: 'Chiffrer et enregistrer' })
const source = (place: number) => `/#/manage/sources/s${place}`
const edit = (place: number) => `/#/manage/sources/edit/s${place}`
const understood = (page: Page) => sheet(page).getByRole('checkbox', { name: 'J’ai compris' })
const confirm = (page: Page) => sheet(page).getByRole('button', { name: 'Supprimer partout' })

type Sources = NonNullable<NonNullable<Parameters<Actions['join']>[0]>['sources']>
const withSources = (page: Page, sources: Sources, use: (go: (to: string) => Promise<void>) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await page.clock.setFixedTime(new Date('2026-12-29T19:20:00Z'))
    await openPage(page, address)
    await act(page, 'join', { wrote: { tv: 2 }, sources })
    await act(page, 'openLists')
    // The lists are read once, and kept: a page that is opened again has them without the storage.
    await page.evaluate((to) => void (location.hash = to.slice(1)), screens.sources)
    await expect(main(page).locator('.row.source')).toHaveCount(sources.length)
    for (const [place, { channels }] of sources.entries()) if (channels) await expect(main(page).locator('.row.source').nth(place)).toContainText(/\d chaîne/)
    await use(async (to) => {
      await page.goto('about:blank')
      await openPage(page, address + to)
      await act(page, 'openLists')
      await page.evaluate(() => document.fonts.ready)
    })
  })
/** All that the page holds, whether or not it is seen: a field that is hidden behind dots has its value there. */
const inPage = (page: Page) => page.evaluate(() => [document.documentElement.outerHTML, document.title, location.href, ...[...document.querySelectorAll('input')].map(({ value, placeholder }) => `${value} ${placeholder}`)].join('\n'))
const expectNoSecret = async (page: Page) => {
  const held = await inPage(page)
  expect(secrets.filter((secret) => held.includes(secret))).toEqual([])
}
const startDeletion = async (page: Page) => {
  await main(page).getByRole('button', { name: 'Supprimer la source' }).click()
  await expect(sheet(page)).toBeVisible()
}
const deleteIt = async (page: Page) => {
  await startDeletion(page)
  await understood(page).check()
  await confirm(page).click()
  await expect(heading(page)).toHaveText('Sources')
}

test('each source is told by its type, its channels and its last change, and what opens it is shown nowhere', async ({ page }) => {
  await withSources(page, everything, async (go) => {
    await go(screens.sources)
    const rows = main(page).locator('.row.source')
    await expect(rows).toHaveCount(5)
    await expect(rows.nth(0)).toContainText('Xtream · 3 chaînes')
    await expect(rows.nth(0)).toContainText('Dernière modification : 27 déc. 2026')
    await expect(rows.nth(1)).toContainText('M3U · 1 chaîne')
    await expect(rows.nth(2)).toContainText('« Portail » attend une TV')
    await expect(rows.nth(3)).toContainText('Fichier M3U · 1 chaîne')
    await expectNoSecret(page)
    await rows.nth(0).click()
    await expect(heading(page)).toHaveText('Source')
    for (const words of ['Maison', 'Xtream', host, '3 chaînes', 'Toutes les 24 heures', '−1:30']) await expect(main(page)).toContainText(words)
    await page.getByRole('link', { name: 'Modifier la source' }).click()
    await expect(field(page, 'Nom de la source')).toHaveValue('Maison')
    await page.getByRole('link', { name: 'Retour' }).click()
    await expect(heading(page)).toHaveText('Source')
    await expect(main(page)).toContainText('Maison')
    for (const place of everything.keys()) {
      for (const to of [source(place), edit(place)]) {
        await go(to)
        await expect(main(page).locator('h2, form').first()).toBeVisible()
        await expectNoSecret(page)
        // The path of an address, and its port, may tell the account: the host alone is shown.
        const held = await inPage(page)
        for (const part of [`${host}/tv`, `${host}:`, 'portal.php', 'portail.example/']) expect(held).not.toContain(part)
      }
    }
    await go(source(2))
    await expect(main(page)).toContainText('portail.example')
    await expect(main(page)).toContainText('Allumez une TV pour publier ses chaînes.')
    await go(source(4))
    await expect(main(page)).toContainText('L’adresse et le compte de cette source ne sont pas arrivés ici')
    await go('/#/manage/sources/nowhere')
    await expect(main(page)).toContainText('Cette source n’est plus dans votre coffre.')
  })
})

test('a list that this browser cannot have has no count, and says so', async ({ page }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + source(0))
    await act(page, 'join', { wrote: { tv: 2 }, sources: [house] })
    await act(page, 'openLists', 0)
    await expect(main(page)).toContainText('nombre inconnu pour l’instant')
    await startDeletion(page)
    await expect(sheet(page)).toContainText('nombre inconnu pour l’instant')
    await page.keyboard.press('Escape')
    await act(page, 'openLists')
    await expect(main(page)).toContainText('3 chaînes')
  })
})

test('a field left empty stays as it was, and only what was changed is written', async ({ page }) => {
  await withSources(page, [house, portal], async (go) => {
    await go(edit(0))
    for (const name of ['Adresse du serveur, ou lien get.php', 'Nom d’utilisateur', 'Mot de passe']) {
      await expect(field(page, name)).toHaveValue('')
      await expect(field(page, name)).toHaveAttribute('placeholder', 'Inchangé')
    }
    await field(page, 'Nom de la source').fill('Salon')
    // Meanwhile, somebody else chose something else of it.
    await act(page, 'write', [{ record: 'source/s0', field: 'refresh_interval_ms', value: 43_200_000 }])
    await save(page).click()
    await expect(heading(page)).toHaveText('Source')
    await expect(told(page)).toContainText('Source modifiée.')
    await expect(main(page)).toContainText('Toutes les 12 heures')
    const opened = ['XTREAM', 'https', host, '/tv', user, password]
    expect((await act(page, 'kept'))[0]).toEqual({ name: 'Salon', access: opened })
    expect(await act(page, 'sourceOf', 's0')).toMatchObject({ name: 'Salon', refresh_interval_ms: 43_200_000, offset_minutes: -90 })
    expect(JSON.stringify(await act(page, 'told'))).not.toContain(password)

    await go(edit(0))
    await field(page, 'Mot de passe').fill('un-autre')
    await field(page, 'Mise à jour, app ouverte').selectOption({ label: 'Toutes les 48 heures' })
    await field(page, 'Décalage des programmes').selectOption({ label: '+2:00' })
    await save(page).click()
    await expect(told(page)).toContainText('Une TV relira ses chaînes avec votre saisie.')
    expect((await act(page, 'kept'))[0]!.access).toEqual([...opened.slice(0, 5), 'un-autre'])
    expect(await act(page, 'sourceOf', 's0')).toMatchObject({ refresh_interval_ms: 172_800_000, offset_minutes: 120 })
    expect(await inPage(page)).not.toContain('un-autre')

    await go(edit(1))
    await field(page, 'Adresse MAC').fill('001a79000001')
    await save(page).click()
    await expect(heading(page)).toHaveText('Source')
    expect((await act(page, 'kept'))[1]!.access).toEqual(['STALKER', 'http', 'portail.example', '/portal.php', '00:1A:79:00:00:01', 'carte-fictive'])
  })
})

test('nothing is written when nothing was changed', async ({ page }) => {
  await withSources(page, everything, async (go) => {
    for (const place of everything.keys()) {
      await go(edit(place))
      const before = await act(page, 'waiting')
      await save(page).click()
      await expect(heading(page)).toHaveText('Source')
      expect(await act(page, 'waiting')).toBe(before)
      await page.waitForTimeout(100)
      await expect(told(page), 'nothing is said to have been changed').toBeEmpty()
    }
  })
})

test('what is typed is checked as for a new source, and the one of the vault stays as it was', async ({ page }) => {
  await withSources(page, [house, { ...house, name: 'Chalet', access: `XTREAM/https/${host}/%2Ftv/un-autre/${password}` }], async (go) => {
    await go(edit(0))
    const server = field(page, 'Adresse du serveur, ou lien get.php')
    const before = await act(page, 'kept')
    await server.fill(`https://${host}/?x=1`)
    await save(page).click()
    await expect(page.getByRole('alert')).toHaveText('Cette adresse n’est pas valide. Exemple : https://fournisseur.example')
    await expect(server).toBeFocused()
    await server.fill(`https://${host}/tv`)
    await field(page, 'Nom d’utilisateur').fill('un-autre')
    await save(page).click()
    await expect(page.getByRole('alert')).toHaveText('Cette source est déjà dans votre coffre, sous le nom « Chalet ».')
    expect(await act(page, 'kept')).toEqual(before)

    // As when it is added, a link fills the account.
    await server.fill('')
    await server.evaluate((input: HTMLInputElement) => {
      input.value = 'http://autre.example/get.php?username=lien&password=du-lien'
      input.dispatchEvent(new InputEvent('input', { bubbles: true }))
    })
    await expect(server).toHaveValue('http://autre.example')
    await expect(main(page)).toContainText('Lien get.php reconnu')
    await page.clock.setFixedTime(new Date('2001-01-01T00:00:00Z'))
    await save(page).click()
    await expect(page.getByRole('alert')).toHaveText('Rien n’a été modifié : la date et l’heure de cet appareil sont fausses.')
    await page.clock.setFixedTime(new Date('2026-12-29T19:21:00Z'))
    await save(page).click()
    await expect(heading(page)).toHaveText('Source')
    expect((await act(page, 'kept'))[0]!.access).toEqual(['XTREAM', 'http', 'autre.example', '', 'lien', 'du-lien'])
  })
})

const changedMeanwhile = /ont changé pendant votre saisie\. Rien n’a été enregistré/
const accessOf = (page: Page, access: string) => act(page, 'write', [{ record: 'source/s0', field: 'access', value: access }])
const refusedThenDone = async (page: Page, name: string, typed: string, now: string[], after: string[]) => {
  const waiting = await act(page, 'waiting')
  await field(page, name).fill(typed)
  await field(page, 'Nom de la source').fill('Salon')
  await save(page).click()
  await expect(page.getByRole('alert')).toHaveText(changedMeanwhile)
  await expect(page.getByRole('alert')).toBeFocused()
  await expect(page.getByRole('alert')).toBeInViewport()
  expect((await act(page, 'kept'))[0]).toEqual({ name: 'Maison', access: now })
  expect(await act(page, 'waiting'), 'nothing is written, not even the name').toBe(waiting)
  // The form is that of what is there now.
  await expect(field(page, name)).toHaveValue('')
  await expect(field(page, 'Nom de la source')).toHaveValue('Maison')
  await expectNoSecret(page)
  await field(page, name).fill(typed)
  await save(page).click()
  await expect(heading(page)).toHaveText('Source')
  expect((await act(page, 'kept'))[0]!.access).toEqual(after)
}

test('an account is never written with the address of another: what changed since the form was opened is said', async ({ page }) => {
  await withSources(page, [house], async (go) => {
    await go(edit(0))
    await accessOf(page, 'XTREAM/http/autre.example/%2Fb/u2/p2')
    const now = ['XTREAM', 'http', 'autre.example', '/b', 'u2', 'p2']
    await refusedThenDone(page, 'Mot de passe', 'nouveau', now, [...now.slice(0, 5), 'nouveau'])

    // The other way round: the address here, the account elsewhere.
    await act(page, 'write', [{ record: 'source/s0', field: 'name', value: 'Maison' }])
    await go(edit(0))
    await accessOf(page, 'XTREAM/http/autre.example/%2Fb/u3/p3')
    await refusedThenDone(page, 'Adresse du serveur, ou lien get.php', 'http://troisieme.example', ['XTREAM', 'http', 'autre.example', '/b', 'u3', 'p3'], ['XTREAM', 'http', 'troisieme.example', '', 'u3', 'p3'])

    // What does not open it is changed all the same.
    await go(edit(0))
    await accessOf(page, 'XTREAM/http/autre.example/%2Fb/u4/p4')
    await field(page, 'Nom de la source').fill('Salon')
    await save(page).click()
    await expect(told(page)).toHaveText('Source modifiée.')
    expect((await act(page, 'kept'))[0]).toEqual({ name: 'Salon', access: ['XTREAM', 'http', 'autre.example', '/b', 'u4', 'p4'] })
  })
})

test('a MAC address is never written with the portal of another', async ({ page }) => {
  await withSources(page, [{ ...portal, name: 'Maison' }], async (go) => {
    await go(edit(0))
    await accessOf(page, 'STALKER/https/autre.example/%2Fportal.php/00:1A:79:00:00:02/autre-carte')
    const now = ['STALKER', 'https', 'autre.example', '/portal.php', '00:1A:79:00:00:02', 'autre-carte']
    await refusedThenDone(page, 'Adresse MAC', '001A79000003', now, [...now.slice(0, 4), '00:1A:79:00:00:03', 'autre-carte'])
  })
})

test('of two tabs that change what opens a source, the second one is told', async ({ page }) => {
  await withSources(page, [house], async (go) => {
    await go(edit(0))
    await field(page, 'Mot de passe').fill('du-premier')
    const other = await page.context().newPage()
    await openPage(other, page.url())
    await field(other, 'Adresse du serveur, ou lien get.php').fill('http://autre.example')
    await save(other).click()
    await expect(heading(other)).toHaveText('Source')
    await save(page).click()
    await expect(page.getByRole('alert')).toHaveText(changedMeanwhile)
    expect((await act(page, 'kept'))[0]!.access).toEqual(['XTREAM', 'http', 'autre.example', '', user, password])
    await other.close()
  })
})

test('nothing is written over what this browser cannot read any more', async ({ page }) => {
  await withSources(page, [house], async (go) => {
    await go(edit(0))
    await field(page, 'Mot de passe').fill('nouveau')
    await accessOf(page, 'of a later version')
    const waiting = await act(page, 'waiting')
    await save(page).click()
    await expect(page.getByRole('alert')).toHaveText(changedMeanwhile)
    await expect(main(page)).toContainText('L’adresse et le compte de cette source ne sont pas arrivés ici')
    await expect(field(page, 'Mot de passe')).toHaveCount(0)
    expect(await act(page, 'waiting')).toBe(waiting)
  })
})

test('a name that was emptied is asked for', async ({ page }) => {
  await withSources(page, [house], async (go) => {
    await go(edit(0))
    const waiting = await act(page, 'waiting')
    await field(page, 'Nom de la source').fill('  ')
    await field(page, 'Mot de passe').fill('nouveau')
    await save(page).click()
    await expect(page.getByRole('alert')).toHaveText('Écrivez un nom.')
    await expect(field(page, 'Nom de la source')).toBeFocused()
    expect(await act(page, 'waiting')).toBe(waiting)
  })
})

test('the serial number of a portal is taken away by a tick', async ({ page }) => {
  await withSources(page, [portal, { ...portal, name: 'Sans', access: 'STALKER/http/autre.example/%2Fportal.php/00:1A:79:00:00:00/' }, house], async (go) => {
    for (const place of [1, 2]) {
      await go(edit(place))
      await expect(field(page, 'Nom de la source')).toBeVisible()
      await expect(main(page).getByRole('checkbox')).toHaveCount(0)
    }
    await go(edit(0))
    await field(page, 'Numéro de série (facultatif)').fill('de-trop')
    await main(page).getByRole('checkbox', { name: 'Effacer le numéro de série' }).check()
    await expect(field(page, 'Numéro de série (facultatif)')).toHaveCount(0)
    await save(page).click()
    await expect(heading(page)).toHaveText('Source')
    expect((await act(page, 'kept'))[0]!.access).toEqual(['STALKER', 'http', 'portail.example', '/portal.php', '00:1A:79:00:00:00', ''])
  })
})

test('in a household with a child, nobody changes or deletes a source before saying who is there', async ({ page }) => {
  await withSources(page, [house], async (go) => {
    await act(page, 'write', [
      { record: 'profile/child', field: 'name', value: 'Petit' },
      { record: 'profile/child', field: 'created_at', value: 2 },
      { record: 'profile/child', field: 'is_child', value: 1 },
    ])
    for (const to of [source(0), edit(0)]) {
      await go(to)
      if (to === source(0)) await expect(main(page), 'it is shown to whoever is there').toContainText(host)
      await expect(main(page).getByRole('button', { name: 'Petit' })).toBeVisible()
      await expect(main(page).getByRole('button', { name: 'Supprimer la source' })).toHaveCount(0)
      await expect(main(page).getByRole('link', { name: 'Modifier la source' })).toHaveCount(0)
      await expect(main(page).getByRole('textbox')).toHaveCount(0)
    }
    await main(page).getByRole('button', { name: 'Petit' }).click()
    await expect(main(page)).toContainText('Ceci est un profil enfant.')
    await expect(main(page).getByRole('textbox')).toHaveCount(0)
    await page.evaluate(() => [localStorage, sessionStorage].forEach((kept) => kept.removeItem('qorvel.profile')))
    await go(source(0))
    await main(page).getByRole('button', { name: 'Viewer' }).click()
    await expect(main(page).getByRole('button', { name: 'Supprimer la source' })).toBeVisible()
  })
})

test('without the network, a deletion is said to leave later', async ({ page }) => {
  await withSources(page, [house, list], async (go) => {
    await go(source(0))
    await act(page, 'openWhole', true)
    await deleteIt(page)
    await expect(told(page)).toHaveText('Source supprimée ici : Maison. Vos autres appareils le sauront au retour du réseau.')
    // Nothing but that is told to the others.
    expect((await act(page, 'told')).entries).toMatchObject([{ record: 'deleted_sources', element: 's0' }])
    await go(source(1))
    await act(page, 'openWhole')
    await deleteIt(page)
    await expect(told(page)).toHaveText('Source supprimée : Liste')
  })
})

test('a deletion that the storage does not take is said to be made here alone, whatever the reason', async ({ page }) => {
  await withSources(page, [house, list, portal, lost], async (go) => {
    const here = (name: string) => `Source supprimée ici : ${name}. Vos autres appareils ne le savent pas encore.`
    for (const [place, name, status, type] of [[0, 'Maison', 507, 'storage_full'], [1, 'Liste', 400, 'malformed']] as const) {
      await go(source(place))
      await act(page, 'openWhole')
      await act(page, 'refuseEntries', status, type)
      await deleteIt(page)
      await expect(told(page), name).toHaveText(here(name))
    }
    await go(source(2))
    await act(page, 'openWhole')
    await deleteIt(page)
    await expect(told(page)).toHaveText('Source supprimée : Portail')
    // It is told as it goes: this browser is found to have lost its place just after, once what left is taken, as that says all is well.
    await act(page, 'idle')
    await act(page, 'tellOut')
    await expect(told(page)).toHaveText(here('Portail'))
  })
})

test('in a household without any profile, a source is shown, and changed once all of the vault is here', async ({ page }) => {
  await withSources(page, [house, list], async (go) => {
    await act(page, 'write', [{ record: 'deleted_profiles', element: 'viewer', isIn: true }])
    await go(source(0))
    await expect(main(page)).toContainText(host)
    await expect(main(page)).toContainText('Xtream')
    await main(page).getByRole('link', { name: 'Modifier la source' }).click()
    await field(page, 'Nom de la source').fill('Salon')
    await save(page).click()
    await expect(told(page)).toHaveText('Source modifiée.')
    await deleteIt(page)
    expect((await act(page, 'kept')).map(({ name }) => name)).toEqual(['Liste'])

    await act(page, 'partial')
    await go(source(1))
    await expect(main(page)).toContainText('M3U')
    await expect(main(page)).toContainText('Aucun profil n’est connu ici, et une partie du coffre manque encore.')
    await expect(main(page).getByRole('link', { name: 'Modifier la source' })).toHaveCount(0)
    await expect(main(page).getByRole('button', { name: 'Supprimer la source' })).toHaveCount(0)
    await go(edit(1))
    await expect(main(page)).toContainText('Aucun profil n’est connu ici, et une partie du coffre manque encore.')
    await expect(main(page).getByRole('textbox')).toHaveCount(0)
  })
})

test('a source that was deleted elsewhere while it was edited is not brought back', async ({ page }) => {
  await withSources(page, [house], async (go) => {
    await go(edit(0))
    await field(page, 'Nom de la source').fill('Salon')
    await act(page, 'remove', 'Maison')
    await save(page).click()
    await expect(main(page)).toContainText('Cette source n’est plus dans votre coffre.')
    expect(await act(page, 'kept')).toEqual([])
  })
})

test('a deletion says what goes, offers a backup, and is made once it was said to be understood', async ({ page }) => {
  await withSources(page, [house, list], async (go) => {
    await act(page, 'write', [
      { record: 'favorites/viewer', element: 'channel/s0/0', isIn: true },
      { record: 'favorites/viewer', element: 'channel/s0/1', isIn: true },
      { record: 'favorites/viewer', element: 'channel/s1/0', isIn: true },
      { record: 'personal_group/viewer/g', field: 'name', value: 'Soir' },
      { record: 'personal_group/viewer/g', element: 'channel/s0/0', isIn: true },
      { record: 'hidden/viewer', element: 'channel/s0/2', isIn: true },
      { record: 'channel_meta/s0/0', field: 'name', value: 'La mienne' },
    ])
    await go(source(0))
    await expect(main(page)).toContainText('3 chaînes')
    await startDeletion(page)
    await expect(sheet(page).getByRole('heading')).toHaveText('Supprimer « Maison » ?')
    await expect(sheet(page)).toContainText('Elle est supprimée de tous vos appareils et de tous les profils. C’est sans retour.')
    await expect(sheet(page).locator('li')).toHaveText(['3 chaînes', '2 favoris', '1 chaîne dans vos groupes', '1 élément masqué', '1 chaîne ou groupe au nom, numéro ou logo modifié', 'Ses films et séries, et le guide qu’elle annonce s’il ne sert à aucune autre source'])
    await expect(sheet(page)).toContainText('Un appareil éteint la supprimera à sa prochaine ouverture de QorveL')
    expect((await focused(page))?.name).toBe('Annuler')
    await expect(confirm(page)).toHaveCount(0)
    const download = page.waitForEvent('download')
    await sheet(page).getByRole('button', { name: 'Télécharger une sauvegarde' }).click()
    expect((await download).suggestedFilename()).toMatch(/qorvel/i)
    await understood(page).check()
    await expect(confirm(page)).toBeVisible()
    await understood(page).uncheck()
    await expect(confirm(page)).toHaveCount(0)
    await understood(page).check()
    await page.keyboard.press('Escape')
    expect(await act(page, 'kept')).toHaveLength(2)

    await act(page, 'openWhole')
    await startDeletion(page)
    await expect(understood(page)).not.toBeChecked()
    await understood(page).check()
    await confirm(page).click()
    await expect(heading(page)).toHaveText('Sources')
    await expect(told(page)).toContainText('Source supprimée : Maison')
    await expect(main(page).locator('.row.source')).toHaveCount(1)
    expect((await act(page, 'kept')).map(({ name }) => name)).toEqual(['Liste'])
    expect(await act(page, 'elements', 'favorites/viewer')).toEqual(['channel/s1/0'])
  })
})

test('a television that was off says things of a source that is gone: it stays so, and the same one added again is another', async ({ page }) => {
  await withSources(page, [house], async (go) => {
    await act(page, 'write', [{ record: 'favorites/viewer', element: 'channel/s0/0', isIn: true }])
    await go(source(0))
    await deleteIt(page)
    await act(page, 'receive', [{ record: 'source/s0', field: 'name', value: 'Renommée' }, { record: 'source/s0', field: 'refresh_interval_ms', value: 1 }, { record: 'favorites/viewer', element: 'channel/s0/1', isIn: true }], -1)
    expect(await act(page, 'kept')).toEqual([])
    expect(await act(page, 'elements', 'favorites/viewer')).toEqual([])

    await go(screens.addSource)
    await field(page, 'Adresse du serveur, ou lien get.php').fill(`https://${host}/tv`)
    await field(page, 'Nom d’utilisateur').fill(user)
    await field(page, 'Mot de passe').fill(password)
    await field(page, 'Nom (facultatif)').fill('Maison')
    await save(page).click()
    await expect(heading(page)).toHaveText('Sources')
    await expect(main(page)).toContainText('« Maison » attend une TV')
    expect((await act(page, 'kept')).map(({ name }) => name)).toEqual(['Maison'])
    const address = await main(page).locator('.row.source').getAttribute('href')
    expect(address).not.toContain('sources/s0')
    expect(await act(page, 'elements', 'favorites/viewer')).toEqual([])
  })
})

test('the storage is asked to delete the list and the file of a source once it has the deletion, whenever that is', async ({ page }) => {
  await withSources(page, [file, house], async (go) => {
    await go(source(0))
    await deleteIt(page)
    // Its file, and what the television published.
    expect(await act(page, 'forgotten')).toEqual([])
    await act(page, 'forgotten', 503)
    await act(page, 'openWhole')
    expect(await act(page, 'waiting')).toBe(0)
    expect(await act(page, 'forgotten')).toHaveLength(1)
    // What the storage would not do then is asked again, the page being another one.
    await go(screens.sources)
    await act(page, 'openWhole')
    const asked = await act(page, 'forgotten')
    expect(asked).toHaveLength(2)
    expect(asked).toContain('f0'.repeat(16))
    await act(page, 'exchange')
    expect(await act(page, 'forgotten')).toEqual([])

    // One that it refuses to delete is left to it, and the other sources keep theirs.
    await go(source(1))
    await deleteIt(page)
    await act(page, 'forgotten', 409)
    await act(page, 'openWhole')
    expect(await act(page, 'forgotten')).toHaveLength(1)
    expect(await act(page, 'exchange')).toBeNull()
    expect(await act(page, 'forgotten')).toEqual([])
  })
})

test('a child sees the sources, and is sent to the PIN to change them', async ({ page }) => {
  await withSources(page, [house], async (go) => {
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await go(source(0))
    await expect(main(page)).toContainText('Ceci est un profil enfant. Pour modifier ou supprimer cette source')
    await expect(main(page).getByRole('button').filter({ hasNotText: 'Réessayer' })).toHaveText(['Donner un code PIN'])
    await expect(main(page).getByRole('link')).toHaveCount(0)
    await go(edit(0))
    await expect(main(page)).toContainText('Ceci est un profil enfant.')
    await expect(main(page).getByRole('textbox')).toHaveCount(0)
  })
})

const long = { ...house, name: 'Fournisseur'.repeat(9) }
test('the pages of a source fit in every language, and are gone through with the keyboard', async ({ page }) => {
  test.setTimeout(240_000)
  await withSources(page, [long, file, portal, lost], async (go) => {
    await act(page, 'write', [
      { record: 'favorites/viewer', element: 'channel/s0/0', isIn: true },
      { record: 'channel_meta/s0/0', field: 'name', value: 'La mienne' },
    ])
    for (const language of languages) {
      await choose(page, 'language', language)
      for (const to of [source(0), edit(0), edit(1), edit(2), source(3)]) {
        await go(to)
        await expect(main(page).locator('h2, form').first()).toBeVisible()
        await expectToFit(page, `${to} ${language}`)
      }
      await go(source(0))
      await main(page).locator('button.lost').click()
      await sheet(page).getByRole('checkbox').check()
      await expectToFit(page, `the deletion ${language}`)
    }
    await choose(page, 'language', 'fr')
    for (const to of [source(0), edit(0)]) {
      await go(to)
      await expect(main(page).locator('h2, form').first()).toBeVisible()
      await page.evaluate(() => {
        document.body.tabIndex = -1
        document.body.focus()
      })
      await expectReached(page, to)
    }
  })
})

for (const [size, viewport] of [['phone', null], ['computer', { width: 1280, height: 800 }]] as const) {
  for (const theme of ['dark', 'light']) {
    test(`the pages of a source, ${theme}, ${size}: as drawn, accessible`, async ({ page }) => {
      if (viewport) await page.setViewportSize(viewport)
      await withSources(page, everything, async (go) => {
        await act(page, 'write', [{ record: 'favorites/viewer', element: 'channel/s0/0', isIn: true }])
        await act(page, 'openWhole')
        expect(await act(page, 'waiting')).toBe(0)
        await choose(page, 'theme', theme)
        const as = async (name: string) => {
          await expect(page).toHaveScreenshot(`source-${name}-${theme}-${size}.png`)
          await expectAccessible(page, name)
        }
        await go(screens.sources)
        await expect(main(page)).toContainText('Xtream · 3 chaînes')
        await as('all')
        await go(source(0))
        await expect(main(page)).toContainText('3 chaînes')
        await as('one')
        await startDeletion(page)
        await understood(page).check()
        await as('deletion')
        await go(edit(0))
        await expect(main(page).locator('form')).toBeVisible()
        await as('edit')
      })
    })
  }
}
