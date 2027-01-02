import { expect, type Page, type Request } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectReached, expectToFit, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

// What Chromium itself writes for an answer that is lost, or a refusal.
test.use({ locale: 'fr-BE', timezoneId: 'Europe/Brussels', expectedProblem: /^Failed to load resource: (net::ERR_FAILED|the server responded with a status of 400)/ })

const act = actOn<Actions>()
type Household = Parameters<Actions['join']>[0]

/** Fictive hosts and accounts only. */
const [host, user, password] = ['fournisseur.example', 'compte-fictif', 'secret-fictif']
const link = `http://${host}:8080/get.php?username=${user}&password=${password}&type=m3u_plus`

type Site = { go(screen: keyof typeof screens): Promise<void>; asked: Request[] }

/** The site in a browser of a household, at a fixed time. */
async function withVault(page: Page, household: Household | null, use: (site: Site) => Promise<void>): Promise<void> {
  await page.clock.setFixedTime(new Date('2026-12-23T19:20:00Z'))
  const asked: Request[] = []
  page.on('request', (request) => void asked.push(request))
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address)
    if (household) await act(page, 'join', household)
    await use({
      asked,
      async go(screen) {
        await page.goto('about:blank')
        await openPage(page, address + screens[screen])
        await page.evaluate(() => document.fonts.ready)
      },
    })
  })
}

const main = (page: Page) => page.getByRole('main')
const heading = (page: Page) => page.getByRole('heading', { level: 1 })
const whole: Household = { wrote: { tv: 2, box: 94 }, sources: [{ name: 'Maison', isPublished: true }, { name: 'Chalet', isPublished: false }] }

test.describe('home', () => {
  test('the ring comes with the devices, the sources and the time of the last sync', async ({ page }) => {
    await withVault(page, whole, async ({ go }) => {
      await go('home')
      await expect(main(page).locator('svg.vault')).toBeVisible()
      await expect(main(page)).toContainText('Coffre ouvert')
      await expect(main(page)).toContainText('3 appareils · 2 sources')
      await expect(main(page)).toContainText('Dernière synchronisation : 20:20')
    })
  })

  test('a source that waits is said, and a forgotten device is taken out in two gestures', async ({ page }) => {
    await withVault(page, whole, async ({ go }) => {
      await go('home')
      await expect(page.getByRole('heading', { name: 'À vérifier' })).toBeVisible()
      await expect(main(page).locator('.card b')).toHaveText(['Aucune nouvelle de « Ancienne box » depuis 94 jours', '« Chalet » attend une TV'])
      await act(page, 'openWhole', true)
      await main(page).getByRole('button', { name: 'Retirer du coffre · Ancienne box' }).click()
      await page.getByRole('dialog').getByRole('button', { name: 'Retirer du coffre' }).click()
      await expect(heading(page)).toHaveText('Appareils')
      await go('home')
      await expect(main(page).locator('.card').first()).toContainText('Retrait demandé')
      await expect(main(page).getByRole('button')).toHaveCount(0)
    })
  })

  test('nothing to say, nothing is said', async ({ page }) => {
    await withVault(page, { wrote: { tv: 2, box: 60 }, sources: [{ name: 'Maison', isPublished: true }] }, async ({ go }) => {
      await go('home')
      await expect(main(page)).toContainText('3 appareils · 1 source')
      await expect(page.getByRole('heading', { name: 'À vérifier' })).toHaveCount(0)
    })
  })

  test('a browser that was away accuses nobody, and says how old what it knows is', async ({ page }) => {
    await withVault(page, { wrote: { tv: 90, box: 90 }, readDaysAgo: 80 }, async ({ go }) => {
      await go('home')
      await expect(main(page)).toContainText('Dernière synchronisation : 4 oct. 2026')
      await expect(main(page).locator('.card')).toHaveCount(0)
    })
  })

  test('a vault that was never read says so', async ({ page }) => {
    await withVault(page, { readDaysAgo: null }, async ({ go }) => {
      await go('home')
      await expect(main(page)).toContainText('Pas encore synchronisé')
      await expect(main(page).locator('.card')).toHaveCount(0)
    })
  })

  test('without a vault, or when it does not open, every screen says so and asks for no secret', async ({ page }) => {
    await withVault(page, null, async ({ go }) => {
      for (const screen of ['home', 'sources', 'addSource'] as const) {
        await go(screen)
        await expect(main(page)).toContainText('Ce site n’est pas encore relié à votre TV.')
        await expect(main(page).getByRole('link', { name: 'Relier ce site' })).toHaveAttribute('href', '#/pair')
      }
      await act(page, 'join', {})
      await act(page, 'spoil')
      for (const screen of ['home', 'sources', 'addSource'] as const) {
        await go(screen)
        await expect(main(page)).toContainText('Ce navigateur n’a pas pu ouvrir son coffre.')
      }
    })
  })

  test('a vault that does not open can be tried again, then what else to do is said', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await act(page, 'spoil')
      await go('home')
      const again = page.getByRole('button', { name: 'Recharger' })
      const isLoaded = page.waitForEvent('load')
      await again.click()
      await isLoaded
      await expect(main(page)).toContainText('Le coffre ne s’ouvre toujours pas. Fermez les autres onglets du site')
      await expect(again).toBeVisible()
      for (const language of languages) {
        await choose(page, 'language', language)
        await go('home')
        await expect(main(page).getByRole('button')).toBeVisible()
        await expectToFit(page, language)
      }
      await expectAccessible(page, 'closed')
      // It is a first failure again, some time later.
      await page.clock.setFixedTime(new Date('2026-12-23T20:20:00Z'))
      await choose(page, 'language', 'fr')
      await go('home')
      await expect(main(page)).toContainText('Ce navigateur n’a pas pu ouvrir son coffre.')
    })
  })
})

test.describe('adding a source', () => {
  const field = (page: Page, name: string) => page.getByLabel(name, { exact: true })
  const server = 'Adresse du serveur, ou lien get.php'
  const save = (page: Page) => page.getByRole('button', { name: 'Chiffrer et enregistrer' })

  test('an Xtream source is added in 5 gestures at most, scrolling included', async ({ page }) => {
    await withVault(page, whole, async ({ go }) => {
      await go('home')
      let gestures = 0
      const tap = async (name: string, role: 'link' | 'button') => {
        const target = page.getByRole(role, { name, exact: true })
        await target.waitFor()
        const isHidden = await target.evaluate((element) => {
          const [box, area] = [element.getBoundingClientRect(), element.closest('main')?.getBoundingClientRect()]
          return area !== undefined && (box.top < area.top || box.bottom > area.bottom)
        })
        gestures += isHidden ? 2 : 1
        await target.tap()
      }
      await tap('Gérer', 'link')
      await tap('Sources', 'link')
      await tap('Ajouter une source', 'link')
      await field(page, server).fill(`https://${host}`)
      await field(page, 'Nom d’utilisateur').fill(user)
      await field(page, 'Mot de passe').fill(password)
      await tap('Chiffrer et enregistrer', 'button')

      await expect(heading(page)).toHaveText('Sources')
      await expect(main(page)).toContainText(`« ${host} » attend une TV`)
      expect(gestures).toBeLessThanOrEqual(5)
      expect((await act(page, 'kept')).at(-1)).toEqual({ name: host, access: ['XTREAM', 'https', host, '', user, password] })
    })
  })

  test('each type has its own few fields', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      const labels = main(page).locator('label')
      await expect(labels).toHaveText([server, 'Nom d’utilisateur', 'Mot de passe', 'Nom (facultatif)'])
      await page.getByRole('button', { name: 'M3U' }).click()
      await expect(labels).toHaveText(['Adresse de la liste M3U', 'Nom (facultatif)'])
      await page.getByRole('button', { name: 'Stalker' }).click()
      await expect(labels).toHaveText(['Adresse du portail', 'Adresse MAC', 'Numéro de série (facultatif)', 'Nom (facultatif)'])
      await expect(main(page)).toContainText('Ce site ne contacte jamais le fournisseur')
    })
  })

  test('a get.php link pasted as the server fills the account', async ({ page, context }) => {
    await context.grantPermissions(['clipboard-read', 'clipboard-write'])
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await page.evaluate((text) => navigator.clipboard.writeText(text), link)
      await field(page, server).focus()
      await page.keyboard.press('Control+V')
      await expect(field(page, server)).toHaveValue(`http://${host}:8080`)
      await expect(field(page, 'Nom d’utilisateur')).toHaveValue(user)
      await expect(field(page, 'Mot de passe')).toHaveValue(password)
      await expect(field(page, 'Mot de passe')).toHaveAttribute('type', 'password')
      await expect(main(page).getByRole('status').last()).toContainText('Lien get.php reconnu')
    })
  })

  test('a link typed letter by letter is read whole, when the field is left', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await field(page, server).pressSequentially(link)
      await expect(field(page, server)).toHaveValue(link)
      await page.keyboard.press('Tab')
      await expect(field(page, server)).toHaveValue(`http://${host}:8080`)
      await expect(field(page, 'Mot de passe')).toHaveValue(password)
    })
  })

  test('a get.php link given as a list is offered as an Xtream source, and stays a list when that is declined', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      const offer = page.getByRole('button', { name: 'Ajouter en source Xtream' })
      await page.getByRole('button', { name: 'M3U' }).click()
      await field(page, 'Adresse de la liste M3U').fill(`http://${host}/liste.m3u`)
      await expect(offer).toHaveCount(0)
      await field(page, 'Adresse de la liste M3U').fill(link)
      await save(page).click()
      await expect(heading(page)).toHaveText('Sources')
      expect((await act(page, 'kept'))[0]!.access).toEqual(['M3U', 'http', `${host}:8080`, '', link])

      await go('addSource')
      await page.getByRole('button', { name: 'M3U' }).click()
      await field(page, 'Adresse de la liste M3U').fill(link)
      await offer.click()
      await expect(page.getByRole('button', { name: 'Xtream', exact: true })).toHaveAttribute('aria-pressed', 'true')
      await save(page).click()
      await expect(heading(page)).toHaveText('Sources')
      expect((await act(page, 'kept'))[1]!.access).toEqual(['XTREAM', 'http', `${host}:8080`, '', user, password])
    })
  })

  test('a portal is kept with its MAC address, under the name typed', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await page.getByRole('button', { name: 'Stalker' }).click()
      await field(page, 'Adresse du portail').fill('http://portail.example/c/')
      await field(page, 'Adresse MAC').fill('001a79000000')
      await field(page, 'Nom (facultatif)').fill('Portail')
      await save(page).click()
      await expect(main(page)).toContainText('« Portail » attend une TV')
      expect(await act(page, 'kept')).toEqual([{ name: 'Portail', access: ['STALKER', 'http', 'portail.example', '/portal.php', '00:1A:79:00:00:00', ''] }])
    })
  })

  test('what is wrong is said beside its field, without what was typed, and nothing is kept', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      const says = async (message: string, name: string) => {
        await save(page).click()
        await expect(page.getByRole('alert')).toHaveText(message)
        await expect(field(page, name)).toBeFocused()
        await expect(field(page, name)).toHaveAttribute('aria-invalid', 'true')
      }
      await says('Remplissez tous les champs qui ne sont pas facultatifs.', server)
      await field(page, server).fill(`http://${host}/?x=1`)
      await says('Remplissez tous les champs qui ne sont pas facultatifs.', 'Nom d’utilisateur')
      await field(page, 'Nom d’utilisateur').fill(user)
      await field(page, 'Mot de passe').fill(password)
      await says('Cette adresse n’est pas valide. Exemple : https://fournisseur.example', server)
      await page.getByRole('button', { name: 'Stalker' }).click()
      await expect(page.getByRole('alert')).toBeEmpty()
      await field(page, 'Adresse du portail').fill('portail.example')
      await field(page, 'Adresse MAC').fill('00:1A')
      await says('Saisissez l’adresse entière du portail, avec sa fin. Exemple : https://portail.example/c/', 'Adresse du portail')
      await field(page, 'Adresse du portail').fill('portail.example/c/')
      await says('L’adresse MAC n’est pas valide : elle compte 12 caractères, de 0 à 9 et de A à F.', 'Adresse MAC')
      expect(await act(page, 'kept')).toEqual([])
    })
  })

  test('a source that cannot be kept is said not to be, and what was typed stays', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await field(page, server).fill(link)
      await page.clock.setFixedTime(new Date('2001-01-01T00:00:00Z'))
      await save(page).click()
      await expect(page.getByRole('alert')).toHaveText('La source n’a pas été enregistrée. Vérifiez la date et l’heure de cet appareil, puis réessayez.')
      await expect(field(page, 'Mot de passe')).toHaveValue(password)
      await expect(save(page)).toBeEnabled()
      expect(await act(page, 'kept')).toEqual([])
    })
  })

  test('the focus stays on the button when nothing could be kept', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await field(page, server).fill(link)
      await page.clock.setFixedTime(new Date('2001-01-01T00:00:00Z'))
      await act(page, 'slowSealing', 200)
      await save(page).focus()
      await page.keyboard.press('Enter')
      await expect(page.getByRole('alert')).toContainText('n’a pas été enregistrée')
      await expect(save(page)).toBeFocused()
    })
  })

  test('two taps keep one source', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await field(page, server).fill(link)
      await save(page).evaluate((button: HTMLButtonElement) => {
        button.click()
        button.click()
      })
      await expect(heading(page)).toHaveText('Sources')
      expect(await act(page, 'kept')).toHaveLength(1)
    })
  })

  test('a source that is there already is told by its name instead of being added twice', async ({ page }) => {
    const long = 'Fournisseur'.repeat(9)
    await withVault(page, {}, async ({ go }) => {
      const add = async (typed: string, name = '') => {
        await go('addSource')
        await field(page, server).fill(typed)
        await field(page, 'Nom (facultatif)').fill(name)
        await save(page).click()
      }
      await add(link, long)
      await expect(heading(page)).toHaveText('Sources')
      const first = await act(page, 'kept')

      // The same account written another way, under another name.
      await add(`HTTP://${host}:8080/get.php?password=${password}&username=${user}`, 'Chalet')
      await expect(page.getByRole('alert')).toHaveText(`Cette source est déjà dans votre coffre, sous le nom « ${long} ».`)
      await expectToFit(page, 'a source that is there')
      await expect(save(page)).toBeEnabled()
      expect(await act(page, 'kept')).toEqual(first)
      expect(await act(page, 'waiting')).toBe(1)

      // Another account of the same server is another source.
      await field(page, 'Mot de passe').fill('un-autre')
      await expect(page.getByRole('alert')).toBeEmpty()
      await save(page).click()
      await expect(heading(page)).toHaveText('Sources')
      expect((await act(page, 'kept')).map(({ name }) => name).sort()).toEqual(['Chalet', long])

      await act(page, 'remove', long)
      await add(link, long)
      await expect(heading(page)).toHaveText('Sources')
      expect((await act(page, 'kept')).map(({ name }) => name).sort()).toEqual(['Chalet', long])
    })
  })

  test('the address and the account are in no request, no address, no console and nowhere in clear on the disk', async ({ page }) => {
    const written: string[] = []
    page.on('console', (message) => void written.push(message.text()))
    await withVault(page, {}, async ({ go, asked }) => {
      await go('addSource')
      const before = asked.length
      await field(page, server).fill(link)
      // By itself, a browser would send the fields that have a name.
      expect(await page.locator('form:not([role=search])').evaluate((form: HTMLFormElement) => [...new FormData(form)])).toEqual([])
      await save(page).click()
      await expect(heading(page)).toHaveText('Sources')
      await go('home')
      await expect(main(page)).toContainText('1 source')

      expect(await act(page, 'waiting')).toBe(1)
      const disk = await act(page, 'onDisk')
      expect(disk.length).toBeGreaterThan(5)
      const origin = new URL(page.url()).origin
      const sent = asked.filter((request) => request.url().startsWith('http'))
      expect(sent.slice(before).filter((request) => request.method() !== 'GET' || request.postData())).toEqual([])
      expect(sent.filter((request) => new URL(request.url()).origin !== origin).map((request) => request.url())).toEqual([])
      for (const secret of [host, user, password]) {
        const places = [...sent.map((request) => request.url()), ...written, ...disk, page.url(), await page.title()]
        expect(places.filter((place) => place.includes(secret)), 'a part of the source is in clear').toEqual([])
      }
    })
  })

  test('a slow press on save keeps a source whose link was typed by hand', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await field(page, server).pressSequentially(link)
      const { x, y, width, height } = (await save(page).boundingBox())!
      await page.mouse.move(x + width / 2, y + height / 4)
      // The field is left there, and its link read.
      await page.mouse.down()
      await expect(field(page, 'Mot de passe')).toHaveValue(password)
      await page.mouse.up()
      await expect(heading(page)).toHaveText('Sources')
      expect(await act(page, 'kept')).toHaveLength(1)
    })
  })

  test('whoever leaves while the source is sealed stays where they went', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await field(page, server).fill(link)
      await act(page, 'slowSealing', 500)
      await save(page).click()
      await page.getByRole('link', { name: 'Accueil' }).click()
      await expect.poll(async () => (await act(page, 'kept')).length).toBe(1)
      await page.waitForTimeout(300)
      await expect(heading(page)).toHaveText('Accueil')
    })
  })

  test('what is typed stays when the vault cannot be read for a while', async ({ page }) => {
    await withVault(page, whole, async ({ go }) => {
      await go('addSource')
      await page.route('**/api/**', (route) => route.abort())
      await field(page, 'Mot de passe').fill(password)
      await act(page, 'failReading', true)
      await act(page, 'open', '11'.repeat(32))
      await page.waitForTimeout(300)
      await expect(field(page, 'Mot de passe')).toHaveValue(password)
      await act(page, 'failReading', false)
      await act(page, 'open', '11'.repeat(32))
      await expect(field(page, 'Mot de passe')).toHaveValue(password)
    })
  })

  test('the time is not blamed for what else cannot be kept', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await page.getByRole('button', { name: 'M3U' }).click()
      await field(page, 'Adresse de la liste M3U').fill(`http://${host}/${'a'.repeat(600_000)}`)
      await save(page).click()
      await expect(page.getByRole('alert')).toHaveText('La source n’a pas été enregistrée : ce navigateur n’a pas pu la garder. Réessayez.')
      expect(await act(page, 'kept')).toEqual([])
    })
  })

  test('a file that the storage refuses is not blamed on the browser', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await page.route('**/api/**', (route) => (route.request().method() === 'PUT' ? route.fulfill({ status: 400, json: { code: 'malformed' } }) : route.abort()))
      await act(page, 'open', '11'.repeat(32))
      await page.getByRole('button', { name: 'M3U' }).click()
      await page.locator('input[type=file]').setInputFiles({ name: 'fictive.m3u', mimeType: 'text/plain', buffer: Buffer.from('http://panneau.example/1.ts') })
      await save(page).click()
      await expect(page.getByRole('alert')).toHaveText('Le stockage a refusé le fichier. La source n’a pas été enregistrée : réessayez.')
      expect(await act(page, 'kept')).toEqual([])
    })
  })

  test('what no storage has yet is told on home and with the sources, whole in every language', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await field(page, server).fill(link)
      await save(page).click()
      await expect(heading(page)).toHaveText('Sources')
      await expect(main(page)).toContainText('Des changements ne sont pas encore envoyés')
      for (const language of languages) {
        await choose(page, 'language', language)
        for (const name of ['home', 'sources'] as const) {
          await go(name)
          await expect(main(page).getByRole('status').first()).toBeVisible()
          await expectToFit(page, `${name} ${language}`)
        }
      }
      await expectAccessible(page, 'sources')
    })
  })

  test('leaving the screen forgets what was typed', async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await go('addSource')
      await field(page, server).fill(link)
      await page.getByRole('link', { name: 'Retour' }).click()
      await page.goBack()
      await expect(field(page, 'Mot de passe')).toHaveValue('')
      await expect(field(page, server)).toHaveValue('')
    })
  })
})

for (const theme of ['dark', 'light'] as const) {
  test(`the edge of a field can be told from what is around it, ${theme}`, async ({ page }) => {
    await withVault(page, {}, async ({ go }) => {
      await choose(page, 'theme', theme)
      await go('addSource')
      const [edge, inside, around] = await page.locator('#source-server').evaluate((input) => {
        const light = (colour: string) => {
          const [red, green, blue] = colour.match(/[\d.]+/g)!.map((part) => Number(part) / 255).map((part) => (part <= 0.04045 ? part / 12.92 : ((part + 0.055) / 1.055) ** 2.4))
          return 0.2126 * red! + 0.7152 * green! + 0.0722 * blue!
        }
        const { borderTopColor, backgroundColor } = getComputedStyle(input)
        return [borderTopColor, backgroundColor, getComputedStyle(document.body).backgroundColor].map(light)
      })
      for (const other of [inside!, around!]) expect((Math.max(edge!, other) + 0.05) / (Math.min(edge!, other) + 0.05)).toBeGreaterThanOrEqual(3)
    })
  })
}

test('with a vault, Tab reaches every action in the order of the page, and shows where it is', async ({ page }) => {
  await withVault(page, whole, async ({ go }) => {
    for (const name of drawn) {
      await go(name)
      await expect(main(page).locator('.card, .row, form').first()).toBeVisible()
      await expectReached(page, name)
      if (name !== 'addSource') continue
      for (const type of ['M3U', 'Stalker']) {
        await page.getByRole('button', { name: type }).click()
        await page.locator('button.primary').click()
        await page.evaluate(() => {
          document.body.tabIndex = -1
          document.body.focus()
        })
        await expectReached(page, type)
      }
    }
  })
})

const drawn = ['home', 'sources', 'addSource'] as const
for (const theme of ['dark', 'light'] as const) {
  test(`with a vault, ${theme}: as drawn, accessible`, async ({ page }) => {
    await withVault(page, whole, async ({ go }) => {
      await choose(page, 'theme', theme)
      for (const name of drawn) {
        await go(name)
        await expect(main(page).locator('h2, .card, .row, form').first()).toBeVisible()
        await expect(page).toHaveScreenshot(`vault-${name}-${theme}.png`)
        await expectAccessible(page, name)
      }
    })
  })
}

test('with a vault, whole in every language, a long name included', async ({ page }) => {
  await withVault(page, { ...whole, sources: [{ name: 'Fournisseur'.repeat(9), isPublished: false }, { name: 'Abonnement'.repeat(9), isPublished: true }] }, async ({ go }) => {
    for (const language of languages) {
      await choose(page, 'language', language)
      for (const name of drawn) {
        await go(name)
        await expect(main(page).locator('h2, .card, .row, form').first()).toBeVisible()
        await expectToFit(page, `${name} ${language}`)
      }
      for (const type of ['M3U', 'Stalker']) {
        await page.getByRole('button', { name: type }).click()
        if (type === 'M3U') await page.locator('#source-url').fill(link)
        await page.locator('button.primary').click()
        if (type === 'Stalker') await expectToFit(page, `${type} ${language}`)
        else await go('addSource')
      }
    }
  })
})
