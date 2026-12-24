import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { recoveryWords } from '../src/crypto/recovery-code.ts'
import { languages } from '../src/texts/index.ts'
import { choose, expectAccessible, expectToFit, open, screens, test } from './checks.ts'
import { secret } from './crypto/assert.ts'
import { SiteServer } from './site-server.ts'
import { Tv } from './tv.ts'

// What Chromium itself writes for an answer that is a refusal, or that never comes.
test.use({ locale: 'fr-BE', expectedProblem: /^Failed to load resource/ })

let server: SiteServer
let tv: Tv
test.beforeEach(async () => {
  tv = await Tv.of(() => server.address)
  await tv.letOtherIn()
  server = new SiteServer(join(import.meta.dirname, '../dist'), (request, response) => tv.api(request, response))
  await server.start()
})
test.afterEach(async ({ page }) => {
  await page.goto('about:blank')
  await server.stop()
})

const main = (page: Page) => page.getByRole('main')
const field = (page: Page) => page.getByLabel('Les 24 mots, dans l’ordre')
const button = (page: Page, name: string) => main(page).getByRole('button', { name, exact: true })
const status = (page: Page) => main(page).getByRole('status')
const linked = 'Ce navigateur est relié à votre coffre.'

async function type(page: Page, words = Tv.words): Promise<void> {
  await open(page, server.address + screens.words)
  await field(page).fill(words)
  await button(page, 'Continuer').click()
}
const names = () => tv.devices.map(({ name, isOut }) => (isOut ? `${name} out` : name))

test('the words show the devices of the vault, then make this browser one of them', async ({ page }) => {
  await open(page, server.address + screens.pair)
  await main(page).getByRole('link', { name: 'Avec mes 24 mots' }).click()
  await field(page).fill(` ${Tv.words.toUpperCase().replaceAll(' ', '\n')} `)
  await button(page, 'Continuer').click()
  await expect(page.getByRole('heading', { name: 'Les appareils de ce coffre' })).toBeFocused()
  await expect(page.getByRole('checkbox', { checked: true })).toHaveCount(2)
  expect(names(), 'nothing is changed before the user said so').toEqual(['Device 1', 'Device 2'])
  await page.getByRole('checkbox', { name: /Device 2/ }).uncheck()
  await expect(page.getByText('Perd sa place')).toBeVisible()
  await expectAccessible(page, 'devices')
  await expectToFit(page, 'devices')
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  await expect(status(page)).toBeFocused()
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android'])
  await page.getByRole('link', { name: 'Entrer' }).click()
  await expect(page.getByText('2 appareils')).toBeVisible()
  await page.reload()
  await expect(page.getByText('2 appareils')).toBeVisible()
  await open(page, server.address + screens.words)
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await expect(status(page)).toHaveText('Ce navigateur est déjà relié à un coffre.')
})

test('a word that is wrong is pointed at, and the storage hears nothing', async ({ page }) => {
  const typed = Tv.words.split(' ')
  await type(page, typed.with(2, 'televisoin').join(' '))
  await expect(status(page)).toHaveText(/^Le mot 3 ne fait pas partie des mots possibles/)
  await expect(field(page)).toBeFocused()
  expect(await field(page).evaluate((element: HTMLTextAreaElement) => element.value.slice(element.selectionStart, element.selectionEnd))).toBe('televisoin')
  await expectAccessible(page, 'a wrong word')
  await field(page).fill(typed.slice(1).join(' '))
  await button(page, 'Continuer').click()
  await expect(status(page)).toHaveText('Il faut 24 mots. Nombre de mots saisis : 23.')
  await field(page).fill([typed[1], typed[0], ...typed.slice(2)].join(' '))
  await button(page, 'Continuer').click()
  await expect(status(page)).toHaveText(/^Ces 24 mots ne vont pas ensemble/)
  expect(tv.asked).toEqual([])
  await field(page).fill(recoveryWords(secret('c7'.repeat(32))).join(' '))
  await button(page, 'Continuer').click()
  await expect(status(page)).toHaveText(/^Il n’y a aucun coffre pour ces 24 mots/)
  expect(tv.asked).toEqual(['GET /recovery'])
})

test('devices that changed meanwhile are shown again, without the words being typed again', async ({ page }) => {
  await type(page)
  await expect(page.getByRole('checkbox')).toHaveCount(2)
  await tv.takeOut('Device 2')
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(/^Les appareils du coffre ont changé entre-temps/)
  await expect(field(page)).toBeFocused()
  await button(page, 'Continuer').click()
  await expect(page.getByRole('checkbox')).toHaveCount(1)
  tv.isAway = true
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(/^Le stockage ne répond pas/)
  tv.isAway = false
  await button(page, 'Continuer').click()
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(names()).toEqual(['Device 1', 'Device 2 out', 'Chrome · Android'])
})

test('a browser that was taken out is offered the words first, which give it a place without its former one', async ({ page }) => {
  await type(page)
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  await tv.takeOut('Chrome · Android')
  await open(page, server.address)
  await expect(page.getByText('Ce navigateur n’a plus accès au coffre')).toBeVisible()
  await expect(main(page).locator('.card :is(a, button)').first()).toHaveText('Avec mes 24 mots')
  await expectAccessible(page, 'taken out')
  await expectToFit(page, 'taken out')
  await main(page).getByRole('link', { name: 'Avec mes 24 mots' }).click()
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await expect(page.getByText(/^Ce navigateur reprend une place/)).toBeVisible()
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  await page.getByRole('link', { name: 'Entrer' }).click()
  await expect(page.getByText('3 appareils')).toBeVisible()
  await expect(page.getByText('Ce navigateur n’a plus accès au coffre')).toBeHidden()
  expect(names()).toEqual(['Device 1', 'Device 2', 'Chrome · Android out', 'Chrome · Android'])
})

test('the words are nowhere but in their field, and go with the page or once they served', async ({ page }) => {
  const sent: string[] = []
  page.on('request', (request) => sent.push(request.url(), JSON.stringify(request.headers()), request.postDataBuffer()?.toString('latin1') ?? ''))
  await type(page)
  await expect(page.getByRole('checkbox')).toHaveCount(2)
  await page.evaluate(() => dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })))
  await expect(field(page)).toHaveValue('')
  await field(page).fill(Tv.words)
  await button(page, 'Continuer').click()
  await button(page, 'Rejoindre le coffre').click()
  await expect(status(page)).toHaveText(linked)
  expect(await page.locator('#words').inputValue()).toBe('')
  const kept = await page.evaluate(async () => {
    const found = [location.href, JSON.stringify(history.state), JSON.stringify({ ...localStorage }), JSON.stringify({ ...sessionStorage })]
    const result = <Result>(request: IDBRequest<Result>) => new Promise<Result>((resolve) => (request.onsuccess = () => resolve(request.result)))
    const walk = (value: unknown): void => {
      if (value instanceof Uint8Array) found.push(new TextDecoder('latin1').decode(value))
      else if (value instanceof Map) [...value].forEach(walk)
      else if (typeof value === 'object' && value !== null) Object.values(value).forEach(walk)
      else found.push(String(value))
    }
    const database = await result(indexedDB.open('qorvel'))
    for (const name of database.objectStoreNames) walk(await result(database.transaction(name).objectStore(name).getAll()))
    database.close()
    return found
  })
  expect(kept.length).toBeGreaterThan(10)
  const [first, second, third] = Tv.words.split(' ')
  const entropy = Buffer.from('c1'.repeat(32), 'hex')
  for (const secretText of [`${first} ${second}`, `${second} ${third}`, entropy.toString('latin1'), entropy.toString('base64url'), entropy.toString('hex')]) {
    expect([...sent, ...kept].filter((text) => text.includes(secretText))).toEqual([])
  }
})

test('one tab at a time joins, whichever way it takes', async ({ page, context }) => {
  await type(page)
  await expect(page.getByRole('checkbox')).toHaveCount(2)
  const other = await context.newPage()
  await type(other)
  await expect(status(other)).toHaveText(/^Un autre onglet est déjà en train/)
  await page.getByRole('link', { name: 'Liste' }).click()
  await button(other, 'Continuer').click()
  await expect(other.getByRole('checkbox')).toHaveCount(2)
  await other.close()
})

for (const theme of ['dark', 'light']) {
  test(`the words, then the devices, ${theme}: as drawn, accessible, whole in every language`, async ({ page }) => {
    test.setTimeout(120_000)
    for (const language of theme === 'dark' ? languages : (['fr'] as const)) {
      await page.goto(server.address)
      await choose(page, 'theme', theme)
      await choose(page, 'language', language)
      await open(page, server.address + screens.words)
      if (language === 'fr') await expect(page).toHaveScreenshot(`words-${theme}.png`)
      await expectAccessible(page, language)
      await expectToFit(page, language)
      await page.locator('#words').fill(Tv.words)
      await page.locator('form .primary').click()
      await page.getByRole('checkbox').last().uncheck()
      if (language === 'fr') await expect(page).toHaveScreenshot(`words-devices-${theme}.png`)
      await expectAccessible(page, language)
      await expectToFit(page, language)
    }
  })
}
