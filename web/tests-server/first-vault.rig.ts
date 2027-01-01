import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { open, screens, test } from '../tests/checks.ts'
import { SiteServer } from '../tests/site-server.ts'
import { apiOfRig, peer } from './rig.ts'
import { pasteWords } from '../tests/words-entry.ts'

test.use({ locale: 'fr-BE', expectedProblem: /^Failed to load resource/ })

const main = (page: Page) => page.getByRole('main')
const sources = () => peer<Record<string, string | null>>('GET', '/sources')

/** Fictive hosts and accounts only. */
const link = 'http://fournisseur.example:8080/get.php?username=compte-fictif&password=secret-fictif'

const rename = async (from: string, to: string) => {
  await peer('POST', '/source/name', { from, to })
  await peer('POST', '/sync/settle')
}

/** What a household does first, from the TV that makes its vault to a change of each side that reaches the other. */
test('a TV makes a vault and puts it on a storage, the site joins it, and each gets what the other changes', async ({ page }) => {
  test.setTimeout(180_000)
  const site = new SiteServer(join(import.meta.dirname, '../dist'), apiOfRig)
  await site.start()
  // RIG_SITE: the origin of a running server that has the site, such as a container behind its proxy, in place of the site and the storage of the rig.
  // Its creation code is that of the rig (RigVault.kt), and it keeps the vault: never a server in use.
  const address = process.env['RIG_SITE'] || site.address
  try {
    const { words } = await peer<{ words: string }>('POST', '/household')
    await peer('POST', '/source', { name: 'Salon', host: 'autre.example', username: 'compte-de-la-tv', password: 'secret-fictif' })
    expect(await peer('GET', '/sync/state'), 'nothing is exchanged without a storage').toMatchObject({ state: 'STOPPED' })
    // The address of the site is that of the storage, as it is for users.
    expect(await peer('POST', '/put', { origin: address, words })).toEqual({ outcome: 'Done' })
    // The exchange that waited for a storage starts by itself.
    await expect.poll(async () => (await peer('GET', '/sync/state'))['state'], { timeout: 30_000 }).toBe('UP_TO_DATE')

    await open(page, address + screens.words)
    await pasteWords(page, words)
    await main(page).getByRole('button', { name: 'Continuer' }).click()
    await main(page).getByRole('button', { name: 'Rejoindre le coffre' }).click()
    await expect(main(page).getByRole('status')).toHaveText('Ce navigateur est relié à votre coffre.', { timeout: 20_000 })
    await main(page).getByRole('link', { name: 'Entrer' }).click()
    await expect(main(page)).toContainText('2 appareils')

    // What the TV had before there was any storage is there.
    await page.goto(address + screens.sources)
    await expect(main(page)).toContainText('Salon', { timeout: 30_000 })

    // From the site to the TV, with its account.
    await page.goto(address + screens.addSource)
    await page.getByLabel('Adresse du serveur, ou lien get.php', { exact: true }).fill(link)
    await main(page).getByRole('button', { name: 'Chiffrer et enregistrer' }).click()
    await expect(main(page)).toContainText('« fournisseur.example » attend une TV')
    await expect.poll(sources, { timeout: 30_000 }).toEqual({ Salon: 'compte-de-la-tv', 'fournisseur.example': 'compte-fictif' })

    // From the TV to the site, whose page is open already and follows.
    await rename('Salon', 'Salon du bas')
    await expect(main(page)).toContainText('« Salon du bas » attend une TV', { timeout: 30_000 })
    await expect(main(page)).toContainText('« fournisseur.example »')

    // What is being typed stays, and the finger where it was, whatever comes meanwhile.
    await main(page).getByRole('link', { name: 'Ajouter une source' }).click()
    const server = page.getByLabel('Adresse du serveur, ou lien get.php', { exact: true })
    await page.getByLabel('Mot de passe', { exact: true }).fill('secret-fictif')
    await server.pressSequentially('http://autre')
    const received = page.waitForResponse(async (response) => /\/entries\?/.test(response.url()) && ((await response.json()) as { entries: unknown[] }).entries.length > 0)
    await rename('Salon du bas', 'Salon du haut')
    await received
    await page.waitForTimeout(1_000)
    await expect(server).toBeFocused()
    await server.pressSequentially('.example')
    await expect(server).toHaveValue('http://autre.example')
    await expect(page.getByLabel('Mot de passe', { exact: true })).toHaveValue('secret-fictif')
    await page.goBack()
    await expect(main(page)).toContainText('« Salon du haut » attend une TV')
  } finally {
    await page.goto('about:blank')
    await peer('POST', '/sync/stop')
    await site.stop()
  }
})
