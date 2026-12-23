import { writeFileSync } from 'node:fs'
import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, test } from './checks.ts'
import type { Actions } from './list/page.tsx'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
const withPage = (page: Page, use: (address: string) => Promise<void>) =>
  withBuiltPage('tests/list', async (address) => {
    await openPage(page, address)
    await use(address)
  })

const lines = (page: Page) => page.getByRole('listitem')
const titles = (page: Page) => page.getByRole('heading', { level: 2 }).allTextContents()
const scrollTo = (page: Page, top: number) => page.locator('main').evaluate((main, to) => void (main.scrollTop = to), top)

test('the list is that of the TV, group by group, and a source without an index waits for a TV', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'small')
    await act(page, 'show')
    expect(await titles(page)).toEqual(['Favoris', 'Evening', 'Belgique', 'France', 'Pays inconnu'])
    expect(await lines(page).locator('span').evaluateAll((all) => all.map((one) => [...one.children].map((part) => part.textContent)))).toEqual([
      ['Alpha', 'FHD · 2 qualités'], ['Beta Info'],
      ['Alpha', 'FHD · 2 qualités'], ['Beta Info'],
      ['Gamma', 'HD'], ['Gamma', 'FHD'], ['My cartoons'],
      ['Epsilon'],
    ])
    await expect(page.getByText('Aucune chaîne dans ce groupe')).toBeVisible()
    await expect(page.getByText('« Cabin » attend une TV')).toBeVisible()
    await expect(page.getByText('Les chaînes de « Attic » sont illisibles')).toBeVisible()
    await expect(page.getByText('Home')).toHaveCount(0)

    await act(page, 'change', 'layout/viewer', { ranking: 'country_theme', show_numbers: 1 })
    await act(page, 'show')
    expect(await titles(page)).toEqual(['Favoris', 'Evening', 'Belgique · Généralistes', 'Belgique · Infos', 'France · Sport', 'France · Jeunesse', 'Pays inconnu · Musique'])
    await expect(lines(page).filter({ hasText: 'Beta Info' }).first()).toContainText('3 · Beta Info')
  })
})

for (const theme of ['dark', 'light'] as const) {
  test(`the list looks as validated, ${theme}`, async ({ page }) => {
    await withPage(page, async (address) => {
      await choose(page, 'theme', theme)
      await openPage(page, address)
      await act(page, 'small')
      await act(page, 'show')
      await page.evaluate(() => document.fonts.ready)
      await expect(page).toHaveScreenshot(`channels-${theme}.png`)
      await expectAccessible(page, theme)
    })
  })
}

test('the list fits a phone in every language', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'small')
    for (const language of languages) {
      await act(page, 'show', language)
      await expectToFit(page, language)
    }
  })
})

test('a household without a source is told that there is nothing to show', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'small', true)
    await act(page, 'show')
    await expect(page.getByText('Aucune chaîne à afficher')).toBeVisible()
    await expect(lines(page)).toHaveCount(0)
  })
})

test('only the lines near the screen are drawn, wherever it is scrolled to', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'many', 10_000)
    await act(page, 'show')
    const height = await page.locator('main').evaluate((main) => main.scrollHeight)
    for (const part of [0, 0.31, 0.5, 0.77, 1]) {
      await scrollTo(page, height * part)
      await expect
        .poll(() =>
          page.evaluate(() => {
            const main = document.querySelector('main')!
            const { left, top, bottom, width } = main.getBoundingClientRect()
            // Every point of the screen is on a line, a heading or a gap of the frame, never on an empty group.
            const seen = [top + 80, (top + bottom) / 2, bottom - 40].map((y) => document.elementFromPoint(left + width / 2, y)?.closest('li, h2') !== null)
            return { seen, few: document.querySelectorAll('li').length < 80 }
          }),
        )
        .toEqual({ seen: [true, true, true], few: true })
    }
    // The last line is that of the last channel of its group.
    const last = lines(page).last()
    await expect(last).toBeInViewport()
    expect(await last.evaluate((line) => [line.getAttribute('aria-posinset') === line.getAttribute('aria-setsize'), line.getBoundingClientRect().height])).toEqual([true, 60])
  })
})

test('a keyboard scrolls the list', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'many', 300)
    await act(page, 'show')
    await page.keyboard.press('Tab')
    expect(await page.evaluate(() => document.activeElement?.getAttribute('aria-label'))).toBe('Liste')
    await page.keyboard.press('PageDown')
    await expect.poll(() => page.locator('main').evaluate((main) => main.scrollTop)).toBeGreaterThan(300)
  })
})

test('10 000 channels show in less than 2 seconds', async ({ page }, testInfo) => {
  test.setTimeout(120_000)
  await withPage(page, async () => {
    const size = await act(page, 'many', 10_000)
    const slowed = await page.context().newCDPSession(page)
    const times: Record<string, unknown> = { channels: 10_000, ...size }
    // As it comes, then with a line for each quality: 10 000 lines, the more to name and to place.
    for (const isGrouped of [1, 0]) {
      await act(page, 'change', 'layout/viewer', { group_variants: isGrouped })
      for (const rate of [1, 4]) {
        await slowed.send('Emulation.setCPUThrottlingRate', { rate })
        const shown = []
        for (let turn = 0; turn < 3; turn++) shown.push(await act(page, 'show'))
        times[`${isGrouped ? 'qualities as one line' : 'a line each'}, cpu / ${rate}`] = shown.map((one) => Object.fromEntries(Object.entries(one).map(([part, value]) => [part, Math.round(value)])))
        await expect(lines(page).first()).toBeVisible()
        // A phone slower than this machine is told, not judged.
        if (rate === 1) for (const { total, lines: count } of shown) expect([2_000 > total, count > (isGrouped ? 6_000 : 9_900)], `${Math.round(total)} ms, ${count} lines`).toEqual([true, true])
      }
    }
    const report = testInfo.outputPath('list-of-10000.json')
    writeFileSync(report, JSON.stringify(times, null, 2))
    await testInfo.attach('list-of-10000.json', { path: report, contentType: 'application/json' })
  })
})
