import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { expectAccessible, expectToFit, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const main = (page: Page) => page.getByRole('main')
const lines = (page: Page) => page.locator('.lines li b')
const channels = ['Fictive Une', 'Fictive Deux']
/** All of them are of one country. */
const ofGroup = `${screens.list}/country/BE`
const household = { wrote: { tv: 1 }, sources: [{ name: 'Maison', isPublished: true, channels }] }

/** With the site as it is published, which asks the storage of the vault by itself: none answers here. */
const testAsPublished = test.extend({ expectedProblem: /^Failed to load resource: (the server responded with a status of 404 |net::ERR_CONNECTION_REFUSED)/ })

testAsPublished('the list of the vault is received, then opens without the storage, and at last without the network', async ({ page, context }) => {
  await withBuiltPage(page, 'tests/vault', async (address, server) => {
    await openPage(page, address + ofGroup)
    await expect(main(page)).toContainText('Ce site n’est pas encore relié à votre TV.')
    await act(page, 'join', household)
    await act(page, 'openLists')
    await expect(lines(page)).toHaveText(channels)
    await expectToFit(page, 'the list of a vault')
    await expectAccessible(page, 'the list of a vault')

    // Everything that this origin keeps, the sealed index included.
    const kept = await act(page, 'onDisk')
    for (const name of [...channels, 'Groupe', 'Maison', 'Viewer']) {
      for (const written of [name, Buffer.from(name).toString('hex')]) expect(kept.filter((one) => one.includes(written)), `${name} is in clear`).toEqual([])
    }

    // The site itself, as it is published, in the same browser.
    server.folder = 'dist'
    await page.goto('about:blank')
    // As below: nothing is under way when the server goes.
    const askedAll = page.waitForEvent('requestfinished', (request) => request.url().endsWith('/changes'))
    await page.goto(address + ofGroup)
    await expect(lines(page)).toHaveText(channels)
    await page.waitForFunction(() => navigator.serviceWorker.controller !== null)
    await askedAll
    await server.stop()
    const again = await context.newPage()
    await again.goto(address + ofGroup)
    await expect(lines(again)).toHaveText(channels)
    await expect(main(again).locator('.card')).toHaveCount(0)
    await server.start()
  })
})

test('what this browser has is there while the storage is asked for the rest, and what does not come is said at the end alone', async ({ page }) => {
  // With the room for the groups and what is said of all of them beside the channels.
  await page.setViewportSize({ width: 1280, height: 800 })
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + ofGroup)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [...household.sources, { name: 'Chalet', isPublished: true, channels: ['Fictive Trois'] }] })
    await act(page, 'openLists', 0)
    await expect(main(page)).toHaveText('Réception des chaînes…')
    await expect(main(page)).toContainText('Les chaînes de « Maison » n’ont pas pu être reçues')
    await act(page, 'openLists', 1)
    const refused = main(page).locator('.card').filter({ hasText: 'Les chaînes de « Chalet » n’ont pas pu être reçues' })
    await expect(refused).toBeVisible()
    await expect(lines(page)).toHaveText(channels)
    await expect(main(page).getByRole('status').first(), 'it is read aloud').toContainText('Chalet')

    await act(page, 'openLists', 0)
    await expect(refused).toHaveCount(0)
    await expect(lines(page)).toHaveText(channels)
    await expect(refused).toBeVisible()
    await act(page, 'openLists')
    await expect(lines(page)).toHaveText([...channels, 'Fictive Trois'])
    await expect(main(page).locator('.card')).toHaveCount(0)
  })
})

test('what was gone from the storage when this browser came is said on the list', async ({ page }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + ofGroup)
    await act(page, 'join', household)
    await act(page, 'openLists')
    await expect(lines(page)).toHaveText(channels)
    const told = page.getByText('n’est pas arrivé ici')
    await expect(told).toHaveCount(0)
    await act(page, 'partial')
    await act(page, 'openLists')
    await page.getByRole('link', { name: 'Retour' }).click()
    await expect(told).toBeVisible()
  })
})

test('a vault that is left is on no screen any more, in no tab, and what was chosen in it is forgotten', async ({ page, context }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + ofGroup)
    await act(page, 'join', household)
    await act(page, 'openLists')
    await expect(lines(page)).toHaveText(channels)
    await page.evaluate(() => localStorage.setItem('qorvel.ranking.viewer', 'theme'))
    await page.evaluate(() => {
      localStorage.setItem('qorvel.profile', 'viewer')
      localStorage.setItem('qorvel.theme', 'light')
    })
    const other = await context.newPage()
    await openPage(other, address + screens.home)
    await expect(main(other)).toContainText('3 appareils')

    await act(other, 'leave')
    for (const tab of [page, other]) await expect(main(tab)).toContainText('Ce site n’est pas encore relié à votre TV.')
    expect(await page.evaluate(() => Object.keys(localStorage))).toEqual(['qorvel.theme'])

    // Another one, whose source has the same name: nothing is left of the one before, though this page was never closed.
    await act(page, 'join', { wrote: { tv: 1 }, sources: [{ name: 'Maison', isPublished: true, channels: ['Fictive Neuve'] }] })
    await act(page, 'openLists')
    await expect(lines(page)).toHaveText(['Fictive Neuve'])
  })
})

test('a storage of another vault is not asked for the lists of this one', async ({ page }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + ofGroup)
    await act(page, 'join', household)
    await act(page, 'openLists', 1, '0c'.repeat(16))
    await expect(main(page)).toContainText('Les chaînes de « Maison » n’ont pas pu être reçues')
    expect(await act(page, 'asked')).toBe(0)
    await act(page, 'openLists')
    await expect(lines(page)).toHaveText(channels)
  })
})

testAsPublished('without the network every screen opens on what is here, and a source that is added is said not to be sent', async ({ page, context }) => {
  await withBuiltPage(page, 'tests/vault', async (address, server) => {
    await openPage(page, address + ofGroup)
    await act(page, 'join', household)
    await act(page, 'openLists')
    await expect(lines(page)).toHaveText(channels)
    server.folder = 'dist'
    await page.goto('about:blank')
    // The last thing the site asks of the storage by itself as it opens, and for seconds after: nothing is under way when the server goes.
    const askedAll = page.waitForEvent('requestfinished', (request) => request.url().endsWith('/changes'))
    await page.goto(address + screens.home)
    await page.waitForFunction(() => navigator.serviceWorker.controller !== null)
    await askedAll
    await server.stop()

    const away = await context.newPage()
    await away.goto(address + screens.home)
    await expect(main(away)).toContainText('Dernière synchronisation')
    await away.goto(address + screens.addSource)
    await away.getByLabel('Adresse du serveur, ou lien get.php', { exact: true }).fill('http://panneau.example/get.php?username=compte-fictif&password=secret-fictif')
    await away.getByRole('button', { name: 'Chiffrer et enregistrer' }).click()
    await expect(main(away)).toContainText('Des changements ne sont pas encore envoyés')
    await expect(main(away)).toContainText('« panneau.example » attend une TV')
    // It is still said by the next page.
    await away.reload()
    await expect(main(away)).toContainText('Des changements ne sont pas encore envoyés')

    // A file is not kept here, and nothing makes believe that it is.
    await away.goto(address + screens.addSource)
    await away.getByRole('button', { name: 'M3U', exact: true }).click()
    await away.locator('input[type=file]').setInputFiles({ name: 'fictive.m3u', mimeType: 'text/plain', buffer: Buffer.from('http://panneau.example/1.ts') })
    await away.getByRole('button', { name: 'Chiffrer et enregistrer' }).click()
    await expect(away.getByRole('alert')).toHaveText('Le stockage ne répond pas. Le fichier n’a pas été envoyé : réessayez.')

    // What the browser keeps of the site itself holds nothing of the vault.
    const cached = await away.evaluate(async () => {
      const all: string[] = []
      for (const name of await caches.keys()) {
        const cache = await caches.open(name)
        for (const request of await cache.keys()) all.push(request.url, new TextDecoder('latin1').decode(await (await cache.match(request))!.arrayBuffer()))
      }
      return all
    })
    expect(cached.length).toBeGreaterThan(2)
    for (const part of [...channels, 'Maison', 'Viewer', 'panneau.example', 'secret-fictif']) expect(cached.filter((one) => one.includes(part)).length, `${part} is in the files of the site`).toBe(0)
    await server.start()
  })
})
