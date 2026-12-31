import { cp, mkdtemp, readFile, rename, rm, writeFile, readdir } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { stampServiceWorker } from '../scripts/service-worker.ts'
import { languages } from '../src/texts/index.ts'
import { choose, expectAccessible, expectToFit, focused, tabTo, test as base } from './checks.ts'
import { SiteServer } from './site-server.ts'

const test = base.extend<{ site: SiteServer }>({
  site: async ({}, use) => {
    const folder = await mkdtemp(join(tmpdir(), 'qorvel-site-'))
    await cp('dist', folder, { recursive: true })
    const site = new SiteServer(folder)
    await site.start()
    await use(site)
    await site.stop()
    await rm(folder, { recursive: true })
  },
})
test.use({ locale: 'fr-BE' })

const title = (page: Page) => page.getByRole('heading', { level: 1 })
const update = (page: Page) => page.getByRole('button', { name: 'Mettre à jour' })
const controlled = (page: Page) => page.waitForFunction(() => navigator.serviceWorker.controller !== null)
const kept = (page: Page) =>
  page.evaluate(async () => {
    const names = await caches.keys()
    const paths = await Promise.all(names.map(async (name) => (await (await caches.open(name)).keys()).map((request) => new URL(request.url).pathname)))
    return { names, paths: paths.flat().sort() }
  })

/** Puts another version of the site in place: a page that says so, and a style sheet under another name. */
async function publish(site: SiteServer, version: string) {
  const page = join(site.folder, 'index.html')
  const sheet = (await readdir(join(site.folder, 'assets'))).find((name) => name.endsWith('.css')) as string
  await rename(join(site.folder, 'assets', sheet), join(site.folder, 'assets', `${version}.css`))
  const html = (await readFile(page, 'utf8')).replace(sheet, `${version}.css`).replace('</head>', `<meta name="edition" content="${version}" /></head>`)
  await writeFile(page, html)
  stampServiceWorker(site.folder)
}
const edition = (page: Page) => page.evaluate(() => document.querySelector('meta[name=edition]')?.getAttribute('content') ?? 'first')

test('the site can be installed, with its name, its icons and its colours', async ({ page, site }) => {
  await page.goto(site.address)
  await controlled(page)
  const devtools = await page.context().newCDPSession(page)
  const { errors, data } = await devtools.send('Page.getAppManifest')
  expect(errors).toEqual([])
  const { installabilityErrors } = await devtools.send('Page.getInstallabilityErrors')
  // The windows of a test are private ones, where nothing can be installed.
  expect(installabilityErrors.map((error) => error.errorId).filter((id) => id !== 'in-incognito')).toEqual([])

  const manifest = JSON.parse(data ?? '') as { name: string; background_color: string; theme_color: string; icons: { src: string; sizes: string; purpose: string }[] }
  expect(manifest).toMatchObject({ name: 'QorveL', background_color: '#0b1524', theme_color: '#0b1524' })
  expect(manifest.icons.map((icon) => `${icon.sizes} ${icon.purpose}`)).toEqual(['192x192 any', '512x512 any', '192x192 maskable', '512x512 maskable'])
  const linked = await page.locator('link[rel*=icon]').evaluateAll((links) => links.map((link) => ({ src: link.getAttribute('href') ?? '', sizes: link.getAttribute('sizes') ?? '' })))
  expect(linked.map((icon) => icon.sizes)).toEqual(['any', '32x32', '16x16', '180x180'])
  for (const { src, sizes } of [...manifest.icons, ...linked]) {
    const size = await page.evaluate(async (address) => {
      const image = new Image()
      image.src = address
      await image.decode()
      return `${image.naturalWidth}x${image.naturalHeight}`
    }, src)
    if (sizes !== 'any') expect(size, src).toBe(sizes)
  }
})

test('once opened, the site opens again without the server, in every language', async ({ page, site, context }) => {
  await page.goto(site.address)
  await controlled(page)
  await site.stop()

  const again = await context.newPage()
  const problems: string[] = []
  again.on('pageerror', (error) => problems.push(error.message))
  await again.goto(site.address)
  await expect(title(again)).toHaveText('Accueil')
  await again.goto(`${site.address}/#/manage/settings/language`)
  for (const [name, heading] of [['English', 'Language of the site'], ['Nederlands', 'Taal van de site'], ['Deutsch', 'Sprache der Website'], ['Español', 'Idioma del sitio']] as const) {
    await again.getByRole('button', { name }).click()
    await expect(title(again)).toHaveText(heading)
  }
  expect(await again.evaluate(() => document.fonts.load('800 20px Archivo').then((faces) => faces.length))).toBe(1)
  expect(problems).toEqual([])
  await site.start()
})

test('only the files of the site are kept, never an answer of the server', async ({ page, site }) => {
  await page.goto(site.address)
  await controlled(page)
  const answer = () => page.evaluate(() => fetch('/v1/vaults/one').then((response) => response.text()))
  expect([await answer(), await answer()]).toEqual(['{"secret":true}', '{"secret":true}'])
  expect(site.asked.filter((path) => path === '/v1/vaults/one')).toHaveLength(2)

  const files = (await readdir(site.folder, { recursive: true, withFileTypes: true })).filter((entry) => entry.isFile()).map((entry) => join(entry.parentPath, entry.name).slice(site.folder.length))
  // The browser is given the compressed copies under the names of the files.
  const expected = files.filter((path) => !/\.(br|gz)$/.test(path)).filter((path) => (path.startsWith('/assets/') && !path.includes('zxing')) || ['/favicon.svg', '/manifest.json'].includes(path))
  const { names, paths } = await kept(page)
  expect(names).toHaveLength(1)
  expect(paths).toEqual(['/', ...expected].sort())
})

test('a new version is offered, waits for a yes, then replaces the old one', async ({ page, site }) => {
  await page.goto(site.address)
  await controlled(page)
  const before = await kept(page)
  await expect(update(page)).toBeHidden()

  await publish(site, 'second')
  await page.reload()
  await expect(update(page)).toBeVisible()
  await page.evaluate(() => document.fonts.ready)
  await expect(page).toHaveScreenshot('update.png')
  await expectAccessible(page, 'update')

  // Not a yes: the version in use stays, whole, although the server no longer has all its files.
  await tabTo(page, 'Plus tard')
  expect(await focused(page)).toMatchObject({ isSeen: true })
  await page.keyboard.press('Enter')
  await expect(update(page)).toBeHidden()
  await page.reload()
  expect(await edition(page)).toBe('first')
  await expect(page.getByRole('navigation')).toHaveCSS('display', 'flex')

  await tabTo(page, 'Mettre à jour')
  expect(await focused(page)).toMatchObject({ isSeen: true })
  await page.keyboard.press('Enter')
  await page.waitForFunction(() => document.querySelector('meta[name=edition]') !== null)
  expect(await edition(page)).toBe('second')
  await expect(title(page)).toHaveText('Accueil')
  await expect(update(page)).toBeHidden()
  const after = await kept(page)
  expect(after.names).toHaveLength(1)
  expect(after.names).not.toEqual(before.names)
  expect(after.paths).toContain('/assets/second.css')
})

/** Counts the times that `page` starts again. */
const starts = (page: Page) => {
  const seen = { count: 0 }
  page.on('framenavigated', () => seen.count++)
  return seen
}

test('a request without an answer has the page start again once, and offer the new version again', async ({ page, site }) => {
  await page.goto(site.address)
  await controlled(page)
  await publish(site, 'second')
  await page.reload()
  await expect(update(page)).toBeVisible()
  // A file that the browser no longer keeps is asked of the server.
  await page.evaluate(async () => {
    for (const name of await caches.keys()) await (await caches.open(name)).delete('/manifest.json')
  })
  site.held = '/manifest.json'
  await page.evaluate(() => void fetch('/manifest.json').catch(() => {}))
  await expect.poll(() => site.asked.at(-1)).toBe('/manifest.json')
  const seen = starts(page)
  await update(page).click()
  const underWay = page.getByRole('button', { name: 'Mise à jour en cours' })
  await expect(underWay).toBeDisabled()
  await expect(page.getByRole('button', { name: 'Plus tard' })).toBeHidden()
  await expectAccessible(page, 'updating')
  expect(seen.count, 'the old version is given time to end what it does').toBe(0)
  await expect(update(page)).toBeEnabled({ timeout: 10_000 })
  await page.waitForTimeout(4000)
  expect(seen.count, 'nothing starts again without another yes').toBe(1)
  expect(await edition(page)).toBe('first')
  site.held = null
  await page.waitForFunction(() => document.querySelector('meta[name=edition]') !== null)
})

test('a page that the old version does not serve starts again on the new one too', async ({ page, site, context }) => {
  await page.goto(site.address)
  await controlled(page)
  await publish(site, 'second')
  await page.reload()
  await expect(update(page)).toBeVisible()
  // Another tab keeps the old version in use, and this one is loaded anew by the server, as when the user asks for it.
  const other = await context.newPage()
  await other.goto(site.address)
  const devtools = await page.context().newCDPSession(page)
  await devtools.send('Page.reload', { ignoreCache: true })
  await page.waitForFunction(() => document.readyState === 'complete' && navigator.serviceWorker.controller === null)
  const seen = starts(page)
  await update(page).click()
  await expect.poll(() => seen.count, { timeout: 8000 }).toBe(1)
  await controlled(page)
  await expect(page.locator('.toast')).toBeHidden()
  await other.waitForFunction(() => document.querySelector('meta[name=edition]') !== null)
})

const wordsTyped = 'abandon abandon'
const wordsField = (page: Page) => page.getByLabel('Les 24 mots, dans l’ordre')

test('a new version is not offered over what is being typed, but once it is left', async ({ page, site }) => {
  await page.goto(`${site.address}/#/pair/words`)
  await controlled(page)
  await wordsField(page).fill(wordsTyped)
  await publish(site, 'second')
  await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')))
  await expect.poll(() => page.evaluate(async () => (await navigator.serviceWorker.getRegistration())?.waiting?.state)).toBe('installed')
  await page.waitForTimeout(300)
  await expect(update(page)).toBeHidden()
  // Without a camera, the code of the TV is typed.
  await page.evaluate(() => void (location.hash = '#/pair'))
  await expect(page.getByLabel('Code court')).toBeVisible()
  await expect(update(page)).toBeHidden()
  await page.evaluate(() => void (location.hash = '#/'))
  await expect(update(page)).toBeVisible()
})

test('a yes in another tab takes nothing of what is being typed here', async ({ page, site, context }) => {
  await page.goto(`${site.address}/#/pair/words`)
  await controlled(page)
  await wordsField(page).fill(wordsTyped)
  await publish(site, 'second')
  const other = await context.newPage()
  await other.goto(site.address)
  await update(other).click()
  await other.waitForFunction(() => document.querySelector('meta[name=edition]') !== null)
  await page.waitForTimeout(1000)
  expect(await edition(page)).toBe('first')
  await expect(wordsField(page)).toHaveValue(wordsTyped)
  await page.evaluate(() => void (location.hash = '#/'))
  await page.waitForFunction(() => document.querySelector('meta[name=edition]') !== null)
  await expect(title(page)).toHaveText('Accueil')
})

test('a page left open hears of a new version when it is looked at again', async ({ page, site }) => {
  await page.goto(site.address)
  await controlled(page)
  await publish(site, 'second')
  await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')))
  await expect(update(page)).toBeVisible()
  expect(await edition(page)).toBe('first')

  for (const language of languages) {
    await choose(page, 'language', language)
    await page.reload()
    await expect(page.locator('html')).toHaveAttribute('lang', language)
    await expect(page.locator('.toast')).toBeVisible()
    await page.evaluate(() => document.fonts.ready)
    await expectToFit(page, `update, ${language}`)
  }
})

test.describe('where a proxy refuses all', () => {
  test.use({ expectedProblem: /^Failed to load resource: the server responded with a status of 403/ })

  test('a site that is kept hardly asks anything, however often it is looked at or loaded again', async ({ page, site }) => {
    await page.goto(site.address)
    await controlled(page)
    await page.waitForTimeout(1500)
    site.isRefused = true
    site.asked.length = 0
    const looked = () => page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')))
    for (let times = 0; times < 20; times++) await looked()
    await expect.poll(() => site.asked).toEqual(['/sw.js'])
    await page.waitForTimeout(500)
    expect(site.asked).toEqual(['/sw.js'])
    for (let times = 0; times < 3; times++) {
      await page.reload()
      await expect(title(page)).toHaveText('Accueil')
      await looked()
      await page.waitForTimeout(1500)
    }
    // The browser asks at each visit by itself, and nothing else does.
    expect(site.asked.length, site.asked.join()).toBeLessThanOrEqual(4)
    site.isRefused = false
  })
})
