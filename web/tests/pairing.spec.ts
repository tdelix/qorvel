import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { choose, expectAccessible, expectToFit, open, screens, test } from './checks.ts'
import { firstKeyring, member, words } from './crypto/household.ts'
import { SiteServer } from './site-server.ts'
import { Tv } from './tv.ts'

test.use({
  locale: 'fr-BE',
  launchOptions: async ({ launchOptions }, use) => {
    await use({ ...launchOptions, args: ['--use-fake-device-for-media-stream'] })
  },
  // What Chromium itself writes for an answer that is a refusal, or that never comes.
  expectedProblem: /^Failed to load resource/,
})

let server: SiteServer
let tv: Tv
test.beforeEach(async ({ context }) => {
  tv = await Tv.of(() => server.address)
  server = new SiteServer(join(import.meta.dirname, '../dist'), (request, response) => tv.api(request, response))
  await server.start()
  await context.grantPermissions(['camera'])
  await context.addInitScript(() => {
    let shown = ''
    class BarcodeDetector {
      static getSupportedFormats = async () => ['qr_code']
      detect = async () => (shown ? [{ rawValue: shown }] : [])
    }
    Object.assign(window, { BarcodeDetector, show: (text: string) => (shown = text) })
  })
})
test.afterEach(async ({ page }) => {
  await page.goto('about:blank')
  await server.stop()
})

const status = (page: Page) => page.getByRole('main').getByRole('status')
const button = (page: Page, name: string) => page.getByRole('main').getByRole('button', { name, exact: true })
const digits = (page: Page) => page.locator('.digits')
const spaced = (code: string) => `${code.slice(0, 3)} ${code.slice(3)}`

async function aim(page: Page, code = tv.showCode()): Promise<void> {
  await open(page, server.address + screens.pair)
  await page.evaluate((text) => (window as unknown as { show(text: string): void }).show(text), code)
}
async function type(page: Page, code = tv.showShortCode()): Promise<void> {
  await open(page, server.address + screens.pair)
  await button(page, 'Saisir le code court').click()
  await page.getByLabel('Code court affiché sur la TV').fill(code)
  await button(page, 'Valider').click()
}
async function pair(page: Page): Promise<void> {
  await aim(page)
  await expect(digits(page)).toHaveText(/./)
  await tv.letIn()
  await expect(status(page)).toHaveText('Ce navigateur est relié à votre coffre.', { timeout: 15_000 })
}
/** Nothing of a vault is kept. The keys of a try that ended may be. */
const kept = (page: Page) =>
  page.evaluate(async () => {
    const [{ name }] = (await indexedDB.databases()) as [{ name: string }]
    return new Promise<string[]>((resolve, reject) => {
      const opening = indexedDB.open(name)
      opening.onerror = () => reject(opening.error)
      opening.onsuccess = () => {
        const asking = opening.result.transaction('device').objectStore('device').getAllKeys()
        asking.onsuccess = () => {
          opening.result.close()
          resolve(asking.result.map(String))
        }
      }
    })
  })

test('three gestures: the code is read, the same digits are on both, a yes on the TV and the vault is there', async ({ page }) => {
  await aim(page)
  await expect(digits(page)).toHaveText(/./)
  await expect(digits(page)).toHaveText(spaced(tv.code!))
  await expect(status(page)).toHaveText('La TV affiche-t-elle ce même code ?')
  await expect(status(page)).toBeFocused()
  expect(tv.guestName).toBe('Chrome · Android')
  expect(await kept(page)).not.toContain('keyrings')
  await tv.letIn()
  await expect(status(page)).toHaveText('Ce navigateur est relié à votre coffre.', { timeout: 15_000 })
  await expect(digits(page)).toBeHidden()
  await page.getByRole('link', { name: 'Entrer' }).click()
  await expect(page.getByText('2 appareils')).toBeVisible()
  await page.reload()
  await expect(page.getByText('2 appareils')).toBeVisible()
})

test('after a short code, nothing goes on before a yes on this side too', async ({ page }) => {
  await type(page)
  await expect(digits(page)).toHaveText(/./)
  await expect(digits(page)).toHaveText(spaced(tv.code!))
  await expect(button(page, 'Non')).toBeFocused()
  await expectAccessible(page, 'short code')
  await expectToFit(page, 'short code')
  expect(tv.asked).not.toContain('POST /pairing/enrolment')
  await tv.letIn()
  await button(page, 'Oui, c’est le même').click()
  await expect(status(page)).toHaveText('Ce navigateur est relié à votre coffre.', { timeout: 15_000 })
})

test('a no closes the mailbox, and nothing is kept', async ({ page }) => {
  await type(page)
  await button(page, 'Non').click()
  await expect(status(page)).toHaveText(/^Les codes diffèrent/)
  await expect(status(page)).toBeFocused()
  await expect.poll(() => tv.isOver).toBe(true)
  expect(await kept(page)).not.toContain('keyrings')
  await button(page, 'Recommencer').click()
  await expect(page.locator('video')).toBeVisible()
})

for (const [name, change] of [
  ['another host', (address: string) => address.replace('127.0.0.1', 'localhost')],
  ['another port', (address: string) => address.replace(/\d+$/, '1')],
  ['another site', () => 'https://vault.example.org'],
] as const) {
  test(`the code of a vault on ${name} asks nothing of any storage`, async ({ page }) => {
    const elsewhere: string[] = []
    page.on('request', (request) => {
      if (!request.url().startsWith(server.address) && /^https?:/.test(request.url())) elsewhere.push(request.url())
    })
    await aim(page, tv.showCode(change(server.address)))
    await expect(status(page)).toHaveText(/^Le coffre de cette TV n’est pas à l’adresse de ce site/)
    expect(tv.asked).toEqual([])
    expect(elsewhere).toEqual([])
    await expect(page.getByRole('main')).not.toContainText('vault.example.org')
  })
}

test('whoever leaves the screen, or the page, gives the pairing up', async ({ page }) => {
  await aim(page)
  await expect(digits(page)).toHaveText(/./)
  await page.getByRole('link', { name: 'Liste' }).click()
  await expect.poll(() => tv.isOver).toBe(true)
  await aim(page)
  await expect(digits(page)).toHaveText(/./)
  expect(tv.isOver).toBe(false)
  // The page stays, for the test not to hang on what the browser still sends once a page is gone: now and then it drops it, and the mailbox then ends by itself.
  await page.evaluate(() => dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })))
  await expect.poll(() => tv.isOver).toBe(true)
  await expect(status(page)).toHaveText(/^Ce code ne mène plus à la TV/)
})

test('a TV that gives up, or that nobody finds, ends it', async ({ page }) => {
  await aim(page)
  await expect(digits(page)).toHaveText(/./)
  tv.giveUp()
  await expect(status(page)).toHaveText(/^Ce code ne mène plus à la TV/, { timeout: 15_000 })
  await expect(digits(page)).toBeHidden()
  await type(page, 'ABCDE 23456')
  await expect(status(page)).toHaveText(/^Ce code ne mène plus à la TV/)
})

test('an answer that is not of the TV, or a vault that is not its own, is told', async ({ page }) => {
  tv.spoil = (response) => response.map((byte, index) => (index === response.length - 1 ? byte ^ 1 : byte))
  await aim(page)
  await expect(status(page)).toHaveText(/^Ce qui est arrivé ne vient pas de l’autre appareil/)
  await expect.poll(() => tv.isOver).toBe(true)
  tv.spoil = (response) => response
  tv.instead = await firstKeyring([member('2')], words('2'))
  await aim(page)
  await expect(digits(page)).toHaveText(/./)
  await tv.letIn()
  await expect(status(page)).toHaveText(/^Le stockage n’a pas donné le coffre de cette TV/, { timeout: 15_000 })
  expect(await kept(page)).not.toContain('keyrings')
})

test('one tab at a time', async ({ page, context }) => {
  await aim(page)
  await expect(digits(page)).toHaveText(/./)
  const other = await context.newPage()
  await aim(other)
  await expect(status(other)).toHaveText(/^Un autre onglet est déjà en train/)
  await other.close()
  await page.getByRole('link', { name: 'Liste' }).click()
  await pair(page)
})

test('a pairing that was cut once the TV had let this browser in is made again with other keys', async ({ page }) => {
  await aim(page)
  await expect(digits(page)).toHaveText(/./)
  await page.goto('about:blank')
  await tv.letIn()
  await pair(page)
  expect(tv.devices).toHaveLength(3)
})

test('a browser taken out of the vault says so, and comes back as another device once the user agreed', async ({ page }) => {
  await pair(page)
  await tv.takeOut()
  await page.getByRole('link', { name: 'Entrer' }).click()
  await page.reload()
  await expect(page.getByText('Ce navigateur n’a plus accès au coffre')).toBeVisible()
  await aim(page)
  await expect(status(page)).toHaveText('Ce navigateur est déjà relié à un coffre.')
  await page.getByRole('link', { name: 'Entrer' }).click()
  await button(page, 'Relier de nouveau').click()
  await expect(button(page, 'Oublier l’ancien accès et relier')).toBeFocused()
  await expect(page.getByText(/Si personne chez vous ne l’a retiré/)).toBeVisible()
  await expect(page.getByText(/sous son ancienne entrée, retirez-la/)).toBeVisible()
  await expectToFit(page, 'taken out')
  await expectAccessible(page, 'taken out')
  await button(page, 'Oublier l’ancien accès et relier').click()
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused()
  await expect(page.locator('video')).toBeVisible()
  await pair(page)
  expect(tv.devices.map(({ isOut }) => isOut)).toEqual([false, true, false])
})

test('nothing of the code or of the token is in the address, the history or the simple storages', async ({ page }) => {
  const code = tv.showCode()
  await aim(page, code)
  await expect(digits(page)).toHaveText(/./)
  await tv.letIn()
  await expect(status(page)).toHaveText('Ce navigateur est relié à votre coffre.', { timeout: 15_000 })
  const seen = await page.evaluate(() => ({ local: { ...localStorage }, session: { ...sessionStorage }, address: location.href, entry: history.state }))
  expect(seen).toEqual({ local: {}, session: {}, address: server.address + screens.pair, entry: null })
})

for (const theme of ['dark', 'light']) {
  test(`the digits to compare, ${theme}: as drawn, accessible, whole in every language`, async ({ page }) => {
    test.setTimeout(90_000)
    for (const language of theme === 'dark' ? languages : (['fr'] as const)) {
      await page.goto(server.address)
      await choose(page, 'theme', theme)
      await choose(page, 'language', language)
      await aim(page)
      await expect(digits(page)).toHaveText(/./)
      if (language === 'fr') await expect(page).toHaveScreenshot(`pair-digits-${theme}.png`, { mask: [digits(page)] })
      await expectAccessible(page, language)
      await expectToFit(page, language)
    }
  })
}
