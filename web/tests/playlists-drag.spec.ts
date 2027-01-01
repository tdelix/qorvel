import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { focused, screens, test } from './checks.ts'
import { Finger, middle } from './finger.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const channels = ['Fictive Une', 'Fictive Deux', 'Fictive Trois']
/** With a playlist of all the channels, in their order. */
const withPlaylist = (page: Page, use: (finger: Finger) => Promise<void>, all = channels) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, `${address}${screens.list}/country/BE`)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [{ name: 'Maison', isPublished: true, channels: all }] })
    await act(page, 'openLists')
    await expect(page.locator('.lines li').first()).toBeVisible()
    await act(page, 'write', [{ record: 'playlist/viewer/tv', field: 'name', value: 'Soir' }, { record: 'playlist/viewer/one', field: 'name', value: 'Seule' }, ...all.map((_, at) => ({ record: 'playlist/viewer/tv', element: `channel/s0/${at}`, isIn: true })), { record: 'playlist/viewer/one', element: 'channel/s0/0', isIn: true }])
    await page.goto('about:blank')
    await openPage(page, address + screens.playlists)
    await expect(names(page).first()).toBeVisible()
    await use(new Finger(page, await page.context().newCDPSession(page)))
  })

const section = (page: Page) => page.locator('.channels section', { has: page.getByRole('heading', { name: 'Soir', exact: true }) })
const names = (page: Page) => section(page).locator('li b')
const line = (page: Page, name: string) => section(page).locator('li', { has: page.getByText(name) })
const handle = (page: Page, name: string) => line(page, name).locator('.handle')
const told = (page: Page) => page.locator('.told')
const scrolled = (page: Page) => page.locator('main').evaluate((main) => main.scrollTop)
const held = (page: Page) => page.locator('.channels li[aria-current]')
const order = async (page: Page) => (await names(page).allTextContents()).map((name) => name.replace(/^\d+ · /, ''))
const [one, two, three] = channels as [string, string, string]

test('a channel is dragged by its handle to another place, written once it is let go of', async ({ page }) => {
  await withPlaylist(page, async (finger) => {
    const before = await act(page, 'waiting')
    await finger.down(await middle(handle(page, three)))
    await finger.by(0, -118)
    await expect(held(page)).toHaveAttribute('aria-posinset', '1')
    expect(await act(page, 'waiting')).toBe(before)
    await finger.up()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    expect(await order(page)).toEqual([three, one, two])
    expect((await focused(page))!.name).toBe(`Actions sur ${three}`)
    expect(await act(page, 'waiting')).toBe(before + 1)
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect.poll(() => order(page)).toEqual(channels)
  })
})

test('nothing is written of a channel that is let go of where it was, out of the list, or given up', async ({ page }) => {
  await withPlaylist(page, async (finger) => {
    const before = await act(page, 'waiting')
    const start = await scrolled(page)
    const isAsBefore = async () => {
      await expect(held(page)).toHaveCount(0)
      expect(await order(page)).toEqual(channels)
      expect(await scrolled(page)).toBe(start)
      expect(await page.locator('.channels li').evaluateAll((lines) => lines.every((line) => (line as HTMLElement).style.transform === ''))).toBe(true)
    }
    const lift = async () => {
      await finger.down(await middle(handle(page, three)))
      await finger.by(0, -118)
      await expect(held(page)).toHaveAttribute('aria-posinset', '1')
    }
    await finger.down(await middle(handle(page, three)))
    await finger.by(0, -10)
    await finger.up()
    await isAsBefore()

    await lift()
    await page.keyboard.press('Escape')
    await isAsBefore()
    await finger.up()
    await isAsBefore()

    await lift()
    await finger.cancel()
    await isAsBefore()

    await lift()
    // Over the title of the page.
    await finger.by(0, 20 - finger.at.y)
    await expect(held(page)).toHaveAttribute('aria-posinset', '3')
    await finger.up()
    await isAsBefore()
    expect(await act(page, 'waiting')).toBe(before)
    // It can be done again after each of those.
    await lift()
    await finger.up()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
  })
})

test('the list goes by when a channel is held near its edge, to the end of the playlist and no further', async ({ page }) => {
  test.setTimeout(60_000)
  const count = 60
  await withPlaylist(
    page,
    async (finger) => {
      const bottom = await page.locator('main').evaluate((main) => main.getBoundingClientRect().bottom)
      await finger.down(await middle(section(page).locator('.handle').first()))
      await finger.by(0, bottom - 6 - finger.at.y, 20)
      await expect(held(page)).toHaveAttribute('aria-posinset', `${count}`, { timeout: 30_000 })
      expect(Math.abs((await middle(held(page))).y - finger.at.y)).toBeLessThan(80)
      await finger.up()
      await expect(told(page)).toContainText('Nouvel ordre enregistré')

      // And back up, until it is given up: the list is again where it was.
      const last = section(page).locator(`li[aria-posinset="${count - 8}"]`)
      // Clear of what is told at the foot of the list.
      await last.evaluate((line) => line.scrollIntoView({ block: 'center' }))
      const start = await scrolled(page)
      await finger.down(await middle(last.locator('.handle')))
      const top = await page.locator('main').evaluate((main) => main.getBoundingClientRect().top)
      await finger.by(0, top + 8 - finger.at.y, 20)
      await expect.poll(() => scrolled(page)).toBeLessThan(start - 600)
      await page.keyboard.press('Escape')
      await expect(held(page)).toHaveCount(0)
      expect(await scrolled(page)).toBeCloseTo(start, 0)
      await finger.up()
    },
    Array.from({ length: count }, (_, at) => `Fictive ${at + 1}`),
  )
})

test('a finger that scrolls moves nothing', async ({ page }) => {
  await withPlaylist(
    page,
    async (finger) => {
      const before = await act(page, 'waiting')
      const start = await scrolled(page)
      await finger.down(await middle(section(page).locator('li').nth(4).locator('b')))
      await finger.by(-20, -240)
      await finger.by(-140, 0)
      await finger.up()
      expect(await scrolled(page)).toBeGreaterThan(start + 150)
      await expect(page.locator('.channels [style*="translate"]')).toHaveCount(0)
      expect(await act(page, 'waiting')).toBe(before)
    },
    Array.from({ length: 40 }, (_, at) => `Fictive ${at + 1}`),
  )
})

test('a mouse drags by the handle, also out of the window, where it lets go of it', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 })
  await withPlaylist(page, async () => {
    const grip = handle(page, three)
    const from = await middle(grip)
    await page.mouse.move(from.x, from.y)
    await page.mouse.down({ button: 'right' })
    await page.mouse.up({ button: 'right' })
    await expect(held(page)).toHaveCount(0)
    await page.mouse.down()
    await page.mouse.move(from.x, from.y - 60, { steps: 5 })
    await expect(held(page)).toHaveAttribute('aria-posinset', '2')
    await page.mouse.move(1500, from.y - 60, { steps: 5 })
    // Out of the list, it is where it was.
    await expect(held(page)).toHaveAttribute('aria-posinset', '3')
    await page.mouse.up()
    await expect(held(page)).toHaveCount(0)
    expect(await order(page)).toEqual(channels)

    await page.mouse.move(from.x, from.y)
    await page.mouse.down()
    await page.mouse.move(from.x, from.y - 60, { steps: 5 })
    await page.mouse.up()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    expect(await order(page)).toEqual([one, three, two])
  })
})

test('the handles leave their room to the names in a narrow list, and are not told to who cannot use them', async ({ page }) => {
  await withPlaylist(page, async () => {
    const grip = handle(page, three)
    await expect(grip).toBeVisible()
    await expect(grip).toHaveAttribute('aria-hidden', 'true')
    // One channel has nowhere to go.
    await expect(page.locator('.channels section', { has: page.getByRole('heading', { name: 'Seule' }) }).locator('.handle')).toHaveCount(0)
    await page.setViewportSize({ width: 320, height: 800 })
    await expect(grip).toBeHidden()
    await page.setViewportSize({ width: 412, height: 800 })
    await page.evaluate(() => void (document.documentElement.style.fontSize = '200%'))
    await expect(grip).toBeHidden()
  })
})
