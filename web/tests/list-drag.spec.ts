import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { focused, test } from './checks.ts'
import { Finger, middle } from './finger.ts'
import type { Actions } from './list/page.tsx'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
const withList = (page: Page, use: (finger: Finger) => Promise<void>, count = 0) =>
  withBuiltPage(page, 'tests/list', async (address) => {
    await openPage(page, address)
    if (count) await act(page, 'many', count)
    else await act(page, 'small')
    await act(page, 'show')
    await use(new Finger(page, await page.context().newCDPSession(page)))
  })

const section = (page: Page, group: string) => page.locator('.channels section', { has: page.getByRole('heading', { name: group, exact: true }) })
const lineOf = (page: Page, group: string, name: string) => section(page, group).locator('li', { has: page.getByText(name, { exact: true }) })
const handle = (page: Page, group: string, name: string) => lineOf(page, group, name).locator('.handle')
const namesOf = (page: Page, group: string) => section(page, group).locator('li b').allTextContents()
const told = (page: Page) => page.locator('.told')
const scrolled = (page: Page) => page.locator('main').evaluate((main) => main.scrollTop)
const held = (page: Page) => page.locator('.channels li[aria-current]')
const bottom = (page: Page) => page.locator('main').evaluate((main) => main.getBoundingClientRect().bottom)

test('a channel is dragged by its handle to another place, written once it is let go of', async ({ page }) => {
  await withList(page, async (finger) => {
    const before = await namesOf(page, 'France')
    expect(before).toEqual(['Gamma', 'Gamma', 'My cartoons'])
    await handle(page, 'France', 'My cartoons').scrollIntoViewIfNeeded()
    const start = await scrolled(page)
    await finger.down(await middle(handle(page, 'France', 'My cartoons')))
    await finger.by(0, -118)
    await expect(held(page)).toContainText('My cartoons')
    expect(await namesOf(page, 'France')).toEqual(['My cartoons', 'Gamma', 'Gamma'])
    // It is where the finger is, and the list did not go by under it.
    expect(Math.abs((await middle(held(page))).y - finger.at.y)).toBeLessThan(3)
    expect(await scrolled(page)).toBe(start)
    expect(await act(page, 'asked')).toEqual([])
    await finger.up()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    await expect(held(page)).toHaveCount(0)
    expect(await act(page, 'asked')).toEqual([{ does: 'move', after: null, before: expect.stringContaining('channel/main/g') }])
    expect(await namesOf(page, 'France')).toEqual(['My cartoons', 'Gamma', 'Gamma'])
    expect((await focused(page))!.name).toBe('Actions sur My cartoons')
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect.poll(() => namesOf(page, 'France')).toEqual(before)
  })
})

test('nothing is written of a channel that is let go of where it was, out of the list, or given up', async ({ page }) => {
  await withList(page, async (finger) => {
    const before = await namesOf(page, 'France')
    const grip = handle(page, 'France', 'My cartoons')
    await grip.scrollIntoViewIfNeeded()
    const start = await scrolled(page)
    const isAsBefore = async () => {
      await expect(held(page)).toHaveCount(0)
      expect(await namesOf(page, 'France')).toEqual(before)
      expect(await scrolled(page)).toBe(start)
      expect(await page.locator('.channels li').evaluateAll((lines) => lines.every((line) => (line as HTMLElement).style.transform === ''))).toBe(true)
    }
    const lift = async () => {
      await finger.down(await middle(grip))
      await finger.by(0, -118)
      await expect(held(page)).toHaveAttribute('aria-posinset', '1')
    }
    await finger.down(await middle(grip))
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
    expect(await act(page, 'asked')).toEqual([])
    // It can be done again after each of those.
    await lift()
    await finger.up()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
  })
})

test('the list goes by when a channel is held near its edge, to the end of the group and no further', async ({ page }) => {
  test.setTimeout(60_000)
  await withList(
    page,
    async (finger) => {
      const group = 'Belgique'
      // A line for each quality: the more of them.
      await act(page, 'change', 'layout/viewer', { group_variants: 0 })
      await act(page, 'redraw')
      const first = section(page, group).locator('li').first()
      await section(page, group).locator('h2').evaluate((heading) => heading.scrollIntoView())
      const name = (await first.locator('b').textContent())!
      const count = Number(await first.getAttribute('aria-setsize'))
      expect(count).toBeGreaterThan(400)
      await finger.down(await middle(first.locator('.handle')))
      await finger.by(0, (await bottom(page)) - 6 - finger.at.y, 20)
      // How long each picture takes, all the way down.
      const pictures = page.evaluate(
        () =>
          new Promise<{ times: number[]; most: number }>((done) => {
            const [times, main]: [number[], Element] = [[], document.querySelector('main')!]
            let [before, top, still, most] = [performance.now(), -1, 0, 0]
            const next = (now: number) => {
              times.push(now - before)
              before = now
              still = main.scrollTop === top ? still + 1 : 0
              top = main.scrollTop
              most = Math.max(most, document.querySelectorAll('.channels li').length)
              if (still > 20) done({ times: times.slice(1, -20), most })
              else requestAnimationFrame(next)
            }
            requestAnimationFrame(next)
          }),
      )
      await page.waitForTimeout(500)
      await expect(held(page)).toContainText(name)
      expect(Math.abs((await middle(held(page))).y - finger.at.y)).toBeLessThan(40)
      const { times, most } = await pictures
      // Those near the screen alone, however many there are.
      expect(most).toBeLessThan(60)
      times.sort((one, other) => one - other)
      console.log(`${count} lines, ${times.length} pictures, median ${Math.round(times[times.length >> 1]!)} ms, 95 % ${Math.round(times[Math.floor(times.length * 0.95)]!)} ms, worst ${Math.round(times.at(-1)!)} ms`)
      expect(times[times.length >> 1]!).toBeLessThan(25)
      await expect(held(page)).toHaveAttribute('aria-posinset', `${count}`)
      // The last line is at the edge: the groups that follow did not come by.
      expect((await section(page, group).boundingBox())!.y + (count + 0.8) * 60).toBeGreaterThan((await bottom(page)) - 60)
      await finger.up()
      await expect(told(page)).toContainText('Nouvel ordre enregistré')
      const [asked] = (await act(page, 'asked')) as { after: string | null; before: string | null }[]
      expect(asked).toMatchObject({ before: null, after: expect.stringMatching(/^channel\/main\//) })

      // And back up, until it is given up: the list is again where it was.
      const last = section(page, group).locator(`li[aria-posinset="${count - 8}"]`)
      // Clear of what is told at the foot of the list.
      await last.evaluate((line) => line.scrollIntoView({ block: 'center' }))
      const start = await scrolled(page)
      await finger.down(await middle(last.locator('.handle')))
      const head = (await page.locator('.list-head').boundingBox())!
      await finger.by(0, head.y + head.height + 4 - finger.at.y, 20)
      await expect.poll(() => scrolled(page)).toBeLessThan(start - 600)
      await page.keyboard.press('Escape')
      await expect(held(page)).toHaveCount(0)
      expect(await scrolled(page)).toBeCloseTo(start, 0)
      await finger.up()
      expect(await act(page, 'asked')).toHaveLength(1)
    },
    10_000,
  )
})

test('what is received while a channel is dragged waits until it is let go of', async ({ page }) => {
  await withList(page, async (finger) => {
    await handle(page, 'France', 'My cartoons').scrollIntoViewIfNeeded()
    await finger.down(await middle(handle(page, 'France', 'My cartoons')))
    await finger.by(0, -118)
    await act(page, 'hide', 'channel/main/e')
    await act(page, 'redraw')
    await expect(page.getByText('Epsilon', { exact: true })).toHaveCount(1)
    await act(page, 'hold')
    await act(page, 'end', 'gone')
    await finger.up()
    // Its new place stays in sight as long as it is being written.
    expect(await namesOf(page, 'France')).toEqual(['My cartoons', 'Gamma', 'Gamma'])
    await act(page, 'goOn')
    await expect(told(page)).toHaveText('Rien n’a été modifié : la liste a changé entre-temps. Vérifiez-la, puis réessayez.')
    expect(await namesOf(page, 'France')).toEqual(['Gamma', 'Gamma', 'My cartoons'])
    await expect(page.getByText('Epsilon', { exact: true })).toHaveCount(0)
  })
})

test('a line that goes far enough to the left is hidden, and shown again', async ({ page }) => {
  await withList(page, async (finger) => {
    const line = lineOf(page, 'France', 'My cartoons')
    await line.scrollIntoViewIfNeeded()
    await finger.down(await middle(line))
    await finger.by(-60, 0)
    expect(await line.evaluate((its) => (its as HTMLElement).style.transform)).not.toBe('')
    await finger.up()
    // Far, then back.
    await finger.down(await middle(line))
    await finger.by(-130, 0)
    await expect(line).toHaveAttribute('data-leaves')
    await finger.by(80, 0)
    await finger.up()
    await finger.down(await middle(line))
    await finger.by(-130, 0)
    await finger.cancel()
    expect(await line.evaluate((its) => (its as HTMLElement).style.transform)).toBe('')
    expect(await act(page, 'chosen')).toEqual([])

    await finger.down(await middle(line))
    await finger.by(-130, 0)
    await finger.up()
    await expect(told(page)).toContainText('Chaîne masquée : My cartoons')
    await expect(line).toHaveCount(0)
    expect((await focused(page))!.name).toBe('Actions sur Gamma')
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(line).toHaveCount(1)
  })
})

test('a heading that goes to the left hides its group, but for those of the user', async ({ page }) => {
  await withList(page, async (finger) => {
    const swipe = async (group: string) => {
      const heading = section(page, group).locator('h2')
      await heading.scrollIntoViewIfNeeded()
      await finger.down(await middle(heading))
      await finger.by(-130, 0)
      await finger.up()
    }
    await swipe('Favoris')
    await swipe('Evening')
    expect(await act(page, 'chosen')).toEqual([])
    await swipe('Belgique')
    await expect(told(page)).toContainText('Pays masqué : Belgique')
    expect(await act(page, 'chosen')).toEqual([['hide', 'country/BE', 'country/BE', null]])
    expect(await namesOf(page, 'Favoris')).toHaveLength(2)
  })
})

test('a finger that scrolls hides and moves nothing, nor does one that comes from the side of the screen', async ({ page }) => {
  await withList(
    page,
    async (finger) => {
      await section(page, 'Belgique').locator('h2').evaluate((heading) => heading.scrollIntoView())
      const line = section(page, 'Belgique').locator('li').nth(4)
      const start = await scrolled(page)
      await finger.down(await middle(line))
      await finger.by(-20, -240)
      // Once it scrolls, going to the left changes nothing.
      await finger.by(-140, 0)
      await finger.up()
      expect(await scrolled(page)).toBeGreaterThan(start + 150)
      await expect(page.locator('.channels [style*="translate"]')).toHaveCount(0)

      const { y } = await middle(section(page, 'Belgique').locator('li').nth(9))
      await finger.down({ x: page.viewportSize()!.width - 6, y })
      await finger.by(-200, 0)
      await finger.up()
      expect(await act(page, 'chosen')).toEqual([])
    },
    900,
  )
})

test('a mouse drags by the handle, and does not hide', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 })
  await withList(page, async () => {
    const grip = handle(page, 'France', 'My cartoons')
    await grip.scrollIntoViewIfNeeded()
    const from = await middle(grip)
    await page.mouse.move(from.x, from.y)
    await page.mouse.down({ button: 'right' })
    await page.mouse.up({ button: 'right' })
    await expect(held(page)).toHaveCount(0)
    await page.mouse.down()
    await page.mouse.move(from.x, from.y - 60, { steps: 5 })
    await expect(held(page)).toHaveAttribute('aria-posinset', '2')
    await page.mouse.up()
    await expect(told(page)).toContainText('Nouvel ordre enregistré')
    expect(await namesOf(page, 'France')).toEqual(['Gamma', 'My cartoons', 'Gamma'])

    const line = await middle(lineOf(page, 'France', 'My cartoons').locator('b'))
    await page.mouse.move(line.x, line.y)
    await page.mouse.down()
    await page.mouse.move(line.x - 200, line.y, { steps: 5 })
    await page.mouse.up()
    expect(await act(page, 'chosen')).toHaveLength(1)
  })
})

test('a mouse that goes out of the window still holds the channel, and lets go of it there', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 })
  await withList(page, async () => {
    const before = await namesOf(page, 'France')
    await handle(page, 'France', 'My cartoons').scrollIntoViewIfNeeded()
    const from = await middle(handle(page, 'France', 'My cartoons'))
    await page.mouse.move(from.x, from.y)
    await page.mouse.down()
    await page.mouse.move(from.x, from.y - 60, { steps: 5 })
    await expect(held(page)).toHaveAttribute('aria-posinset', '2')
    await page.mouse.move(1500, from.y - 60, { steps: 5 })
    // Out of the list, it is where it was.
    await expect(held(page)).toHaveAttribute('aria-posinset', '3')
    await page.mouse.move(from.x, from.y - 118, { steps: 5 })
    await expect(held(page)).toHaveAttribute('aria-posinset', '1')
    await page.mouse.move(1500, from.y, { steps: 5 })
    await page.mouse.up()
    await expect(held(page)).toHaveCount(0)
    expect(await namesOf(page, 'France')).toEqual(before)
    expect(await act(page, 'asked')).toEqual([])
  })
})

test('a finger hides nothing from a child, who could not take it back: the menu does', async ({ page }) => {
  await withList(page, async (finger) => {
    await act(page, 'child')
    await act(page, 'redraw')
    for (const its of [lineOf(page, 'France', 'My cartoons'), section(page, 'Belgique').locator('h2')]) {
      await its.scrollIntoViewIfNeeded()
      await finger.down(await middle(its))
      await finger.by(-130, 0)
      await expect(page.locator('.channels [style*="translate"]')).toHaveCount(0)
      await finger.up()
    }
    expect(await act(page, 'chosen')).toEqual([])
    await page.getByRole('button', { name: 'Actions sur My cartoons' }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Masquer…' }).click()
    await page.getByRole('dialog').getByRole('button', { name: 'Masquer My cartoons' }).click()
    await expect(told(page)).toHaveText('Chaîne masquée : My cartoons')
  })
})

test('the handles leave their room to the names in a narrow list, and are not told to who cannot use them', async ({ page }) => {
  await withList(page, async () => {
    const grip = handle(page, 'France', 'My cartoons')
    await expect(grip).toBeVisible()
    await expect(grip).toHaveAttribute('aria-hidden', 'true')
    // One channel has nowhere to go.
    await expect(handle(page, 'Pays inconnu', 'Epsilon')).toHaveCount(0)
    await page.setViewportSize({ width: 320, height: 800 })
    await expect(grip).toBeHidden()
    await page.setViewportSize({ width: 412, height: 800 })
    await page.evaluate(() => void (document.documentElement.style.fontSize = '200%'))
    await expect(grip).toBeHidden()
  })
})
