import { expect, type Page } from '@playwright/test'
import { pbkdf2Sync } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { entries, namesOf, openGroup, openLine, pick, sheet, told, undo } from './list/in-page.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

// Which engine plays a channel on a device: chosen from the channel, and found again on the page of the device.

const act = actOn<Actions>()
type Said = NonNullable<Parameters<Actions['join']>[0]['said']>
const { card } = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/device-settings-v1.json'), 'utf8')) as { card: object }
const about = { 'about/model': 'Fictive TV 4K', 'about/app_version': '0.0.22', 'about/settings': JSON.stringify(card) }
/** Two qualities of one channel, then others. */
const channels = [
  { name: 'Fictive Une HD', shown: 'Fictive Une', line: 'une', quality: 'HD', rank: 2, under: 'une-hd' },
  { name: 'Fictive Une SD', shown: 'Fictive Une', line: 'une', quality: 'SD', rank: 5, under: 'une-sd' },
  { name: 'Fictive Deux', under: 'deux' },
  { name: 'Fictive Trois', under: 'trois' },
]
const fieldOf = (key: string) => `set/engine.channel/s0/${key}`
const main = (page: Page) => page.getByRole('main')
const engines = async (page: Page, device: 'tv' | 'box' = 'tv') =>
  Object.fromEntries(Object.entries(await act(page, 'deviceRecord', device)).flatMap(([field, value]) => (field.startsWith('set/engine.') && value !== null ? [[field.replace('set/engine.channel/s0/', ''), value]] : [])))
const of = (page: Page, name: string) => sheet(page).getByRole('group', { name, exact: true })
const line = (page: Page) => main(page).getByRole('button', { name: /^Moteur de lecture par chaîne/ })
const withLists = (page: Page, said: Said, use: (address: string) => Promise<void>, at: 'list' | 'manage' = 'list') =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    if (at === 'list') await page.setViewportSize({ width: 1280, height: 800 })
    await openPage(page, address + screens.list)
    await act(page, 'join', { wrote: { tv: 1, box: 1 }, said, sources: [{ name: 'Maison', isPublished: true, channels }] })
    await act(page, 'openLists')
    if (at === 'list') await expect(await namesOf(page, 'Belgique')).toContainText(['Fictive Une'])
    else await openTv(page, address)
    await use(address)
  })
const openTv = async (page: Page, address: string) => {
  await expect(page.locator('.groups li').first()).toBeVisible()
  await page.goto('about:blank')
  await openPage(page, address + screens.manage)
  await main(page).getByRole('link', { name: 'Appareils' }).click()
  await main(page).getByRole('link', { name: 'TV du salon' }).click()
  await expect(line(page)).toBeVisible()
}

test('a channel is played by another engine on the device that lets it be, with all its qualities, and it is taken back', async ({ page }) => {
  await withLists(page, { tv: about, box: { 'about/settings': '{"screen_margin":{"from":0,"to":5}}' } }, async (address) => {
    await openLine(page, 'Fictive Une')
    expect((await entries(page)).at(-1)).toBe('Moteur de lecture…')
    await pick(page, 'Moteur de lecture…')
    await expect(sheet(page)).toHaveAccessibleName('Moteur de lecture de Fictive Une')
    // The old box does not say that it can.
    await expect(sheet(page).getByRole('group')).toHaveCount(1)
    await expect(of(page, 'TV du salon').getByRole('button')).toHaveText(['Automatique', 'Media3', 'libVLC'])
    await expect(of(page, 'TV du salon').locator('[aria-pressed=true]')).toHaveText('Automatique')
    await of(page, 'TV du salon').getByRole('button', { name: 'libVLC' }).click()
    await expect(told(page)).toContainText('Moteur de Fictive Une : libVLC. En attente de « TV du salon ».')
    expect(await engines(page)).toEqual({ 'une-hd': 'libvlc', 'une-sd': 'libvlc' })
    expect(await engines(page, 'box')).toEqual({})
    await openLine(page, 'Fictive Une')
    await pick(page, 'Moteur de lecture…')
    await expect(of(page, 'TV du salon').locator('[aria-pressed=true]')).toHaveText('libVLC')
    await expect(sheet(page)).toContainText('En attente de l’appareil')
    await sheet(page).getByRole('button', { name: 'Fermer' }).click()
    await expect(sheet(page).getByRole('button', { name: 'Moteur de lecture…' })).toBeFocused()
    await page.keyboard.press('Escape')
    await undo(page).click()
    await expect(told(page)).toHaveText('Annulé')
    expect(await engines(page)).toEqual({})
    await openTv(page, address)
    await expect(line(page)).toContainText('Automatique pour toutes les chaînes')
  })
})

test('no device that lets the engine be chosen, no such line in the menu', async ({ page }) => {
  await withLists(page, { tv: { 'about/settings': '{"screen_margin":{"from":0,"to":5}}' } }, async () => {
    await openLine(page, 'Fictive Deux')
    expect(await entries(page)).not.toContain('Moteur de lecture…')
  })
})

test('an engine that the device changed meanwhile is not chosen over', async ({ page }) => {
  await withLists(page, { tv: about }, async () => {
    await openLine(page, 'Fictive Une')
    await pick(page, 'Moteur de lecture…')
    const chosen = of(page, 'TV du salon').getByRole('button', { name: 'libVLC' })
    await expect(chosen).toBeVisible()
    // Before the page has drawn it, as another tab would.
    const record = await act(page, 'recordOf', 'tv')
    await act(page, 'write', [{ record, field: fieldOf('une-hd'), value: 'media3' }])
    await chosen.click()
    await expect(told(page)).not.toContainText('En attente')
    expect(await engines(page)).toEqual({ 'une-hd': 'media3' })
  })
})

test('in a household with a child, the PIN is asked for before an engine is chosen, and a child is offered none', async ({ page }) => {
  await withLists(page, { tv: about }, async (address) => {
    const salt = '5'.repeat(32)
    const child = { name: 'Petit', is_child: 1, created_at: 2, pin_hash: pbkdf2Sync('2468', Buffer.from(salt, 'hex'), 10_000, 32, 'sha256').toString('hex'), pin_salt: salt }
    await act(page, 'write', Object.entries(child).map(([field, value]) => ({ record: 'profile/child', field, value })))
    const openAs = async (profile: string) => {
      await page.evaluate((profile) => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', profile)), profile)
      await page.goto('about:blank')
      await openPage(page, address + screens.list)
      await namesOf(page, 'Belgique')
    }
    await openAs('viewer')
    const pickOne = async () => {
      await openLine(page, 'Fictive Une')
      await pick(page, 'Moteur de lecture…')
      await of(page, 'TV du salon').getByRole('button', { name: 'libVLC' }).click()
      await expect(sheet(page)).toContainText('PIN')
    }
    await pickOne()
    await page.keyboard.press('Escape')
    await expect(sheet(page)).toHaveCount(0)
    expect(await engines(page)).toEqual({})
    await pickOne()
    await page.getByRole('dialog').getByLabel('Code PIN', { exact: true }).fill('2468')
    await page.getByRole('dialog').getByRole('button', { name: 'Valider' }).click()
    await expect(told(page)).toContainText('libVLC')
    expect(await engines(page)).toEqual({ 'une-hd': 'libvlc', 'une-sd': 'libvlc' })
    await openAs('child')
    await openLine(page, 'Fictive Une')
    expect(await entries(page)).not.toContain('Moteur de lecture…')
  })
})

const chosen = { ...about, [fieldOf('une-hd')]: 'libvlc', [fieldOf('une-sd')]: 'libvlc', [fieldOf('trois')]: 'media3', [fieldOf('deux')]: 'of_later', [fieldOf('gone')]: 'libvlc' }

test('the page of the device has all that was chosen, a line each, and puts one back', async ({ page }) => {
  await withLists(
    page,
    { tv: chosen },
    async () => {
      await expect(line(page)).toContainText('4 chaînes réglées')
      await line(page).click()
      await expect(sheet(page).getByRole('heading', { level: 3 })).toHaveText(['Fictive Deux', 'Fictive Trois', 'Fictive Une'])
      await expect(of(page, 'Fictive Deux').locator('[aria-pressed=true]')).toHaveCount(0)
      await expect(sheet(page)).toContainText('1 chaîne absente de cette liste est réglée aussi.')
      await of(page, 'Fictive Une').getByRole('button', { name: 'Automatique' }).click()
      await expect(of(page, 'Fictive Une').locator('[aria-pressed=true]')).toHaveText('Automatique')
      expect(await engines(page)).toEqual({ trois: 'media3', deux: 'of_later', gone: 'libvlc' })
      await sheet(page).getByRole('button', { name: 'Fermer' }).click()
      await expect(line(page)).toContainText('3 chaînes réglées')
      await expect(told(page)).toContainText('Moteur de Fictive Une : Automatique. En attente de « TV du salon ».')
    },
    'manage',
  )
})

test('the engines are reached with the keyboard, and fit every phone in the five languages', async ({ page }) => {
  await withLists(
    page,
    { tv: chosen },
    async () => {
      const its = page.url()
      for (const language of languages) {
        await choose(page, 'language', language)
        await page.goto('about:blank')
        await openPage(page, its)
        const open = main(page).locator('section[aria-labelledby=device-picture] button.row').last()
        await open.focus()
        await page.keyboard.press('Enter')
        await expect(sheet(page).getByRole('heading', { level: 3 })).toHaveCount(3)
        await expectToFit(page, `the engines, ${language}`)
        await page.keyboard.press('Tab')
        expect(await focused(page)).toMatchObject({ isSeen: true, name: 'Media3' })
        await page.keyboard.press('Escape')
      }
    },
    'manage',
  )
})

for (const theme of ['dark', 'light'] as const) {
  for (const [size, viewport] of [['phone', { width: 360, height: 740 }], ['computer', { width: 1280, height: 800 }]] as const) {
    test(`the engines look as validated, ${theme}, ${size}`, async ({ page }) => {
      await withLists(
        page,
        { tv: chosen, box: about },
        async (address) => {
          await page.setViewportSize(viewport)
          await choose(page, 'theme', theme)
          const its = page.url()
          await page.goto('about:blank')
          await openPage(page, its)
          await page.evaluate(() => document.fonts.ready)
          await line(page).click()
          await expect(page).toHaveScreenshot(`engines-device-${theme}-${size}.png`)
          await expectAccessible(page, `the engines of a device, ${theme}`)
          await page.goto('about:blank')
          await openPage(page, address + screens.list)
          await (size === 'phone' ? openGroup(page, 'Belgique') : namesOf(page, 'Belgique'))
          await openLine(page, 'Fictive Une')
          await pick(page, 'Moteur de lecture…')
          await expect(page).toHaveScreenshot(`engines-channel-${theme}-${size}.png`)
          await expectAccessible(page, `the engines of a channel, ${theme}`)
        },
        'manage',
      )
    })
  }
}
