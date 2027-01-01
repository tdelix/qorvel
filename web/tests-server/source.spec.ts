import { createHash, randomBytes } from 'node:crypto'
import { mkdtemp, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { expect, type Page, type Request } from '@playwright/test'
import { withBuiltPage } from '../tests/built-page.ts'
import { expectAccessible, expectToFit, screens, test } from '../tests/checks.ts'
import { actOn, openPage } from '../tests/page-actions.ts'
import type { Actions } from '../tests/vault/page.tsx'
import { withRealServer } from './real-server.ts'

// What Chromium itself writes for an answer of 400 or more, and for one that is lost.
test.use({ locale: 'fr-BE', timezoneId: 'Europe/Brussels', expectedProblem: /^Failed to load resource: (the server responded with a status of (400|409|413) |net::ERR_)/ })

const act = actOn<Actions>()
const vault = '0b'.repeat(16)

/** Fictive hosts and accounts only. */
const [host, user, password] = ['fournisseur.example', 'compte-fictif', 'secret-fictif']
const link = `http://${host}:8080/get.php?username=${user}&password=${password}`

type Site = {
  /** Everything the browser asked, whoever was to answer. */
  asked: Request[]
  /** The site, and what opens the vault there: another browser of the same device goes on with them. */
  address: string
  token: string
  /** What another device asks of the vault. */
  other(method: string, path: string, body?: Uint8Array<ArrayBuffer>): Promise<Response>
  log(): string
}

/** The form to add a source, in a browser of a vault that the server has. */
async function withForm(page: Page, use: (site: Site) => Promise<void>, limits: { quotaMebibytes?: number } = {}): Promise<void> {
  test.setTimeout(120_000)
  const asked: Request[] = []
  page.on('request', (request) => void asked.push(request))
  await withRealServer(async ({ api, creationCode, log }) => {
    await withBuiltPage(
      page,
      'tests/vault',
      async (address) => {
        await openPage(page, address)
        await act(page, 'join', {})
        const keyring = Buffer.from(await act(page, 'keyring'), 'hex')
        const recoveryTokenHash = createHash('sha256').update(randomBytes(32)).digest('base64url')
        const created = await fetch(`${address}/api/v1/vaults`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'X-QorveL-Creation-Code': creationCode },
          body: JSON.stringify({ vault, device: 'd1'.repeat(16), recoveryTokenHash, keyring: keyring.toString('base64url') }),
        })
        expect(created.status).toBe(201)
        const { deviceToken } = (await created.json()) as { deviceToken: string }
        await page.goto('about:blank')
        await openPage(page, address + screens.addSource)
        await act(page, 'open', Buffer.from(deviceToken, 'base64url').toString('hex'))
        const other: Site['other'] = (method, path, body) =>
          fetch(`${address}/api/v1/vaults/${vault}${path}`, { method, headers: { Authorization: `Bearer ${deviceToken}`, 'Content-Type': 'application/octet-stream' }, ...(body && { body }) })
        await use({ asked, address, token: Buffer.from(deviceToken, 'base64url').toString('hex'), other, log })
      },
      api,
    )
  }, limits)
}

const main = (page: Page) => page.getByRole('main')
const unsent = (page: Page) => main(page).locator('.card').filter({ hasText: 'Des changements ne sont pas encore envoyés' })

async function add(page: Page): Promise<void> {
  await page.getByLabel('Adresse du serveur, ou lien get.php', { exact: true }).fill(link)
  await page.getByRole('button', { name: 'Chiffrer et enregistrer' }).click()
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('Sources')
  await expect(main(page)).toContainText(`« ${host} » attend une TV`)
}

const entriesOf = async ({ other }: Site): Promise<Buffer[]> => {
  const { entries } = (await (await other('GET', '/entries')).json()) as { entries: string[] }
  return entries.map((entry) => Buffer.from(entry, 'base64url'))
}

test('a source leaves sealed for the storage, and no request holds a part of it', async ({ page }) => {
  await withForm(page, async (site) => {
    await add(page)
    await expect.poll(() => act(page, 'waiting')).toBe(0)
    await expect(unsent(page)).toHaveCount(0)

    // The storage has it whole, for whoever has the key.
    const entries = await entriesOf(site)
    expect(entries).toHaveLength(1)
    const records = (await act(page, 'read', entries.map((entry) => entry.toString('hex')))) as { record: string; field: string; value: unknown }[]
    expect(records.every(({ record }) => /^source\/[0-9a-f-]{36}$/.test(record))).toBe(true)
    const access = records.find(({ field }) => field === 'access')!.value as string
    for (const part of [host, user, password]) expect(access).toContain(part)

    // What went over the network, as it went and once out of its base64.
    const { origin } = new URL(page.url())
    const asked = site.asked.filter((request) => request.url().startsWith('http'))
    expect(asked.filter((request) => new URL(request.url()).origin !== origin).map((request) => request.url())).toEqual([])
    const sendings = asked.filter((request) => request.method() !== 'GET')
    expect(sendings.map((request) => `${request.method()} ${new URL(request.url()).pathname}`)).toEqual([`POST /api/v1/vaults/${vault}/entries`])
    const body = sendings[0]!.postData()!
    const sent = (JSON.parse(body) as { entries: string[] }).entries.map((entry) => Buffer.from(entry, 'base64url'))
    expect(sent).toEqual(entries)
    const seen = [body, ...sent.map((entry) => entry.toString('latin1')), site.log()]
    for (const request of asked) seen.push(request.url(), JSON.stringify(await request.allHeaders()), request.postData() ?? '')
    for (const part of [host, user, password, link]) {
      for (const written of [part, encodeURIComponent(part), Buffer.from(part).toString('hex'), Buffer.from(part).toString('base64url').slice(0, -2)]) {
        expect(seen.filter((one) => one.includes(written)), 'a part of the source is in clear').toEqual([])
      }
    }
  })
})

test('without the network a source is kept, that is said, and it leaves once the network is back', async ({ page, context }) => {
  await withForm(page, async (site) => {
    await context.setOffline(true)
    await add(page)
    await expect(unsent(page)).toContainText('Le stockage ne répond pas.')
    expect(await act(page, 'waiting')).toBe(1)
    await context.setOffline(false)
    await expect(unsent(page)).toHaveCount(0)
    await expect.poll(() => act(page, 'waiting')).toBe(0)
    expect(await entriesOf(site)).toHaveLength(1)
  })
})

test('a source whose answer was lost is sent again by itself, and is there once', async ({ page }) => {
  await withForm(page, async (site) => {
    await page.route('**/entries', async (route) => {
      await route.fetch()
      await route.abort()
    })
    await add(page)
    await expect(unsent(page)).toContainText('Le stockage ne répond pas.')
    await page.unroute('**/entries')
    await expect(unsent(page)).toHaveCount(0)
    expect(await entriesOf(site)).toHaveLength(1)
  })
})

/** A list of 10 000 channels, of 3 MiB: each address holds the account. */
const bigList = (() => {
  const line = (index: number) => `#EXTINF:-1 tvg-id="fictive-${index}" group-title="Groupe fictif ${index % 40}",Chaîne fictive ${index}\nhttp://${host}:8080/live/${user}/${password}/${index}.ts`
  const all = `#EXTM3U\n${Array.from({ length: 10_000 }, (_, index) => line(index).padEnd(314)).join('\n')}\n`
  return Buffer.from(all)
})()

async function choose(page: Page, content = bigList): Promise<void> {
  await page.getByRole('button', { name: 'M3U', exact: true }).click()
  await page.locator('input[type=file]').setInputFiles({ name: 'liste-de-la-maison.m3u', mimeType: 'application/octet-stream', buffer: content })
  await expect(main(page)).toContainText('liste-de-la-maison.m3u')
}
const save = (page: Page) => page.getByRole('button', { name: 'Chiffrer et enregistrer' })
const attachmentIn = (request: Request) => /\/blobs\/([0-9a-f]{32})$/.exec(new URL(request.url()).pathname)?.[1]

test('a file of 10 000 channels leaves sealed, whole, and no request holds a part of it nor its name', async ({ page }) => {
  await withForm(page, async (site) => {
    expect(bigList.length).toBeGreaterThan(3 * 1024 * 1024)
    await choose(page)
    await save(page).click()
    await expect(main(page)).toContainText('« liste-de-la-maison » attend une TV', { timeout: 30_000 })
    await expect.poll(() => act(page, 'waiting')).toBe(0)

    const puts = site.asked.filter((request) => request.method() === 'PUT')
    expect(puts).toHaveLength(1)
    const sealed = Buffer.from(await (await site.other('GET', `/blobs/${attachmentIn(puts[0]!)}`)).arrayBuffer())
    // 4 MiB, padding included, and what sealing adds to each part.
    expect(sealed.length).toBe(25 + 64 * 65_553)
    const entries = (await entriesOf(site)).map((entry) => entry.toString('hex'))
    expect((await act(page, 'file', entries, sealed.toString('hex'))) === bigList.toString()).toBe(true)

    const seen = [sealed.toString('latin1'), site.log()]
    for (const request of site.asked) seen.push(request.url(), JSON.stringify(await request.allHeaders()), request.postDataBuffer()?.toString('latin1') ?? '')
    for (const entry of await entriesOf(site)) seen.push(entry.toString('latin1'))
    for (const part of [host, user, password, 'liste-de-la-maison', 'EXTINF', 'fictive']) expect(seen.filter((one) => one.includes(part)).length, 'a part of the file is in clear').toBe(0)
  })
})

test('a file that the storage has no room for is told, and nothing of it is kept', async ({ page }) => {
  await withForm(
    page,
    async (site) => {
      await choose(page)
      await save(page).click()
      await expect(page.getByRole('alert')).toHaveText('Le stockage n’a plus assez de place pour ce fichier. La source n’a pas été enregistrée : choisissez un fichier plus petit, ou demandez plus de place pour le coffre à la personne qui gère le stockage.')
      await expect(save(page)).toBeEnabled()
      expect(await act(page, 'kept')).toEqual([])
      expect(await entriesOf(site)).toEqual([])
      // Nor there: the storage is told to forget what it may have, once the file is given up.
      await page.route('**/blobs/*', (route) => route.fulfill({ status: 204 }))
      const forgotten = page.waitForRequest((request) => request.method() === 'DELETE')
      await page.getByRole('button', { name: 'Retirer le fichier' }).click()
      expect(attachmentIn(await forgotten)).toBe(attachmentIn(site.asked.find((request) => request.method() === 'PUT')!))
    },
    { quotaMebibytes: 1 },
  )
})

test('a file whose answer was lost is sent again as it was, and is there once', async ({ page }) => {
  await withForm(page, async (site) => {
    await choose(page)
    await page.route('**/blobs/*', async (route) => {
      await route.fetch()
      await route.abort()
    })
    await save(page).click()
    await expect(page.getByRole('alert')).toHaveText('Le stockage ne répond pas. Le fichier n’a pas été envoyé : réessayez.')
    expect(await act(page, 'kept')).toEqual([])
    await page.unroute('**/blobs/*')
    await save(page).click()
    await expect(main(page)).toContainText('« liste-de-la-maison » attend une TV')
    expect(new Set(site.asked.filter((request) => request.method() === 'PUT').map(attachmentIn)).size).toBe(1)
  })
})

test('a file whose sending was cut before its entry stays at the storage, named by nothing', async ({ page }) => {
  await withForm(page, async (site) => {
    await choose(page)
    // The page goes as the answer comes.
    await page.route('**/blobs/*', async (route) => {
      await route.fetch()
      await page.evaluate(() => void (window.name = 'answered'))
    })
    await save(page).click()
    await expect.poll(() => page.evaluate(() => window.name), { timeout: 30_000 }).toBe('answered')
    const sent = site.asked.find((request) => request.method() === 'PUT')!
    expect(new URL(sent.url()).search).toBe('?for=entry')
    await page.goto('about:blank')
    expect((await site.other('GET', `/blobs/${attachmentIn(sent)}`)).status).toBe(200)
    expect(await entriesOf(site)).toEqual([])
  })
})

test('a browser closed before the entry left, and opened once the storage gave the file up, sends both by itself', async ({ playwright, launchOptions, viewport, userAgent, locale }) => {
  // One whose disk outlives it: what a test is given forgets everything as it closes.
  const disk = await mkdtemp(join(tmpdir(), 'qorvel-browser-'))
  const start = () => playwright.chromium.launchPersistentContext(disk, { ...launchOptions, viewport, userAgent: userAgent!, locale: locale! })
  try {
    let browser = await start()
    await withForm(browser.pages()[0]!, async (site) => {
      const first = browser.pages()[0]!
      await choose(first)
      await browser.route('**/entries', (route) => (route.request().method() === 'POST' ? route.abort() : route.continue()))
      await save(first).click()
      await expect(main(first)).toContainText('« liste-de-la-maison » attend une TV', { timeout: 30_000 })
      await act(first, 'write', [{ record: 'playlist/fictive', field: 'name', value: 'Autre changement' }])
      expect(await act(first, 'waiting')).toBe(2)
      const file = attachmentIn(site.asked.find((request) => request.method() === 'PUT')!)!
      const sealed = Buffer.from(await (await site.other('GET', `/blobs/${file}`)).arrayBuffer())
      await browser.close()

      // As thirty days do: nothing of it is left, and no entry named it.
      expect((await site.other('DELETE', `/blobs/${file}`)).status).toBe(204)
      expect((await site.other('GET', `/blobs/${file}`)).status).toBe(404)

      browser = await start()
      const then = browser.pages()[0]!
      const said: string[] = []
      browser.on('response', (response) => {
        const [method, { pathname, search }] = [response.request().method(), new URL(response.url())]
        if (method !== 'GET') said.push(`${method} ${pathname.split('/').slice(5).join('/')}${search} ${response.status()}`)
      })
      await openPage(then, site.address + screens.sources)
      await act(then, 'open', site.token)
      await expect.poll(() => act(then, 'waiting')).toBe(0)
      expect(said).toEqual(['POST entries 409', `PUT blobs/${file}?for=entry 201`, 'POST entries 200'])
      await expect(main(then)).toContainText('« liste-de-la-maison » attend une TV')
      await expect(unsent(then)).toHaveCount(0)
      await expect(then.getByRole('alert')).toHaveCount(0)

      const back = Buffer.from(await (await site.other('GET', `/blobs/${file}`)).arrayBuffer())
      expect(back.equals(sealed)).toBe(true)
      const entries = await entriesOf(site)
      expect(entries).toHaveLength(2)
      expect((await act(then, 'file', entries.map((entry) => entry.toString('hex')), back.toString('hex'))) === bigList.toString()).toBe(true)
      expect(await act(then, 'files')).toBe(0)
      await browser.close()
    })
  } finally {
    await rm(disk, { recursive: true, force: true })
  }
})

test('a file too large, or that is no list, is refused with nothing sent to the storage', async ({ page }) => {
  await withForm(page, async (site) => {
    const before = site.asked.length
    // Playwright itself hands no file of more than 50 MiB.
    await choose(page, Buffer.from('PK'))
    await save(page).click()
    await expect(page.getByRole('alert')).toHaveText('Ce n’est pas une liste M3U : aucune adresse n’y a été trouvée.')
    await page.evaluate(() => {
      const chosen = new DataTransfer()
      chosen.items.add(new File([new Uint8Array(50 * 1024 * 1024)], 'grande.m3u'))
      const input = document.querySelector<HTMLInputElement>('input[type=file]')!
      input.files = chosen.files
      input.dispatchEvent(new Event('change', { bubbles: true }))
    })
    await expect(main(page)).toContainText('grande.m3u')
    await expectToFit(page, 'a chosen file')
    await expectAccessible(page, 'a chosen file')
    await save(page).click()
    await expect(page.getByRole('alert')).toHaveText('Ce fichier est trop grand : 50 Mio au plus.')
    // The page goes on listening to what the others write.
    expect(site.asked.slice(before).filter((request) => request.url().startsWith('http') && request.method() !== 'GET')).toEqual([])
    // An address may be typed instead.
    await page.getByRole('button', { name: 'Retirer le fichier' }).click()
    await expect(page.getByRole('alert')).toBeEmpty()
    await expect(page.getByLabel('Adresse de la liste M3U', { exact: true })).toBeVisible()
  })
})

test('trying again is said while it lasts', async ({ page }) => {
  await withForm(page, async () => {
    await page.route('**/entries', (route) => route.abort())
    await add(page)
    await expect(unsent(page)).toContainText('Le stockage ne répond pas.')
    await page.unroute('**/entries')
    let go = () => {}
    const held = new Promise<void>((resolve) => (go = resolve))
    await page.route('**/keyring', async (route) => {
      await held
      await route.continue()
    })
    await unsent(page).getByRole('button', { name: 'Réessayer' }).click()
    await expect(unsent(page)).toContainText('Envoi en cours…')
    go()
    await expect(unsent(page)).toHaveCount(0)
  })
})

test('nothing leaves under a wrong clock, which is said, and it leaves once the time is right', async ({ page }) => {
  await withForm(page, async (site) => {
    await page.clock.setFixedTime(new Date(Date.now() + 60 * 60_000))
    await add(page)
    await expect(unsent(page)).toContainText('La date ou l’heure de cet appareil est fausse.')
    // A file is not sent for nothing.
    await page.goto(new URL(screens.addSource, page.url()).href)
    await choose(page)
    await save(page).click()
    await expect(page.getByRole('alert')).toContainText('heure')
    expect(site.asked.filter(attachmentIn)).toEqual([])
    await page.getByRole('link', { name: 'Gérer' }).click()
    await page.getByRole('link', { name: /^Sources/ }).click()
    expect(await entriesOf(site)).toEqual([])
    await page.clock.setFixedTime(new Date())
    await unsent(page).getByRole('button', { name: 'Réessayer' }).click()
    await expect(unsent(page)).toHaveCount(0)
    expect(await entriesOf(site)).toHaveLength(1)
  })
})

test('a storage that is full says so, and the source stays here', async ({ page }) => {
  await withForm(
    page,
    async (site) => {
      // To the last byte.
      for (let size = 1 << 20; size >= 1; size >>= 1) await site.other('PUT', `/blobs/${randomBytes(16).toString('hex')}`, randomBytes(size))
      await add(page)
      await expect(unsent(page)).toContainText('Le stockage est plein et n’accepte plus rien.')
      const again = page.waitForResponse((response) => response.request().method() === 'POST' && response.status() === 413)
      await unsent(page).getByRole('button', { name: 'Réessayer' }).click()
      await again
      await expect(unsent(page)).toContainText('Le stockage est plein et n’accepte plus rien.')
      expect(await act(page, 'waiting')).toBe(1)
      expect(await act(page, 'kept')).toHaveLength(1)
      expect(await entriesOf(site)).toEqual([])
      await expectToFit(page, 'a storage that is full')
      await expectAccessible(page, 'a storage that is full')
      await page.getByRole('link', { name: 'Accueil' }).click()
      await expect(unsent(page)).toContainText('Le stockage est plein')
    },
    { quotaMebibytes: 1 },
  )
})
