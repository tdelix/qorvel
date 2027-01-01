import { writeFileSync } from 'node:fs'
import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { group, groups, line, lines, names, openGroup, sheet, thumb, tick, title, titles, toGroups } from './list/in-page.ts'
import type { Actions } from './list/page.tsx'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
const withPage = (page: Page, use: (address: string) => Promise<void>) =>
  withBuiltPage(page, 'tests/list', async (address) => {
    await openPage(page, address + screens.list)
    await use(address)
  })
const withSmall = (page: Page, use: (address: string) => Promise<void>) =>
  withPage(page, async (address) => {
    await act(page, 'small')
    await act(page, 'show')
    await use(address)
  })
const computer = { width: 1280, height: 800 }
const shown = (page: Page) => lines(page).locator('span').evaluateAll((all) => all.map((one) => [...one.children].map((part) => part.textContent)))
const scrolled = (page: Page) => page.locator('main').evaluate((main) => main.scrollTop)
const scrollTo = (page: Page, top: number) => page.locator('main').evaluate((main, to) => void (main.scrollTop = to), top)

test('the groups are those of the TV, each with its channels on a page of its own', async ({ page }) => {
  await withSmall(page, async () => {
    await expect(title(page)).toHaveText('Liste')
    expect(await titles(page)).toEqual(['Favoris', 'Evening', 'Belgique', 'France', 'Pays inconnu'])
    expect(await groups(page).locator('small').allTextContents()).toEqual(['2', '0', '2', '3', '1'])
    await expect(lines(page)).toHaveCount(0)
    await expect(page.getByText('« Cabin » attend une TV')).toBeVisible()
    await expect(page.getByText('Les chaînes de « Attic » sont illisibles')).toBeVisible()
    await expect(page.getByText('Home')).toHaveCount(0)

    await openGroup(page, 'Belgique')
    await expect(title(page)).toHaveText('Belgique')
    await expect(title(page)).toBeFocused()
    await expect(page).toHaveTitle('Belgique · QorveL')
    expect(new URL(page.url()).hash).toBe('#/list/country/BE')
    // The star tells the favourites wherever they are.
    expect(await shown(page)).toEqual([['Alpha', 'FHD, HD'], ['Beta Info']])
    await expect(page.getByRole('img', { name: 'Favoris' })).toHaveCount(2)
    await toGroups(page)
    await openGroup(page, 'France')
    expect(await shown(page)).toEqual([['Gamma', 'HD'], ['Gamma', 'FHD'], ['My cartoons']])
    await expect(page.getByRole('img', { name: 'Favoris' })).toHaveCount(0)
    await toGroups(page)
    await openGroup(page, 'Evening')
    await expect(page.getByText('Aucune chaîne dans ce groupe')).toBeVisible()
    await toGroups(page)

    await act(page, 'change', 'layout/viewer', { ranking: 'country_theme', show_numbers: 1 })
    await act(page, 'show')
    expect(await titles(page)).toEqual(['Favoris', 'Evening', 'Belgique · Généralistes', 'Belgique · Infos', 'France · Sport', 'France · Jeunesse', 'Pays inconnu · Musique'])
    await openGroup(page, 'Belgique · Infos')
    await expect(names(page)).toHaveText(['3 · Beta Info'])
  })
})

test('back at the groups, they are where they were left, and a group that is opened starts at its top', async ({ page }) => {
  await withPage(page, async (address) => {
    await act(page, 'many', 3_000)
    await act(page, 'show')
    await group(page, 'Turquie').scrollIntoViewIfNeeded()
    const before = await scrolled(page)
    expect(before).toBeGreaterThan(200)
    await openGroup(page, 'Turquie')
    expect(await scrolled(page)).toBe(0)
    const down = 1_000
    await scrollTo(page, down)
    await page.waitForTimeout(100)
    await page.goBack()
    await expect(group(page, 'Turquie').getByRole('link')).toBeFocused()
    expect(await scrolled(page)).toBe(before)
    // The way forward of the browser goes where one was, a group that is chosen starts at its top.
    await page.goForward()
    await expect.poll(() => scrolled(page)).toBe(down)
    await toGroups(page)
    await openGroup(page, 'Turquie')
    expect(await scrolled(page)).toBe(0)

    // Read again there, it is that group, which leads back to all of them.
    await openPage(page, address + new URL(page.url()).hash)
    await page.reload()
    await page.waitForFunction(() => 'actions' in window)
    await act(page, 'many', 3_000)
    await act(page, 'show')
    await expect(title(page)).toHaveText('Turquie')
    await toGroups(page)
    await expect(title(page)).toHaveText('Liste')
    expect(new URL(page.url()).hash).toBe('#/list')
  })
})

test('a group that goes away while it is open is said to be gone, with a way to the others', async ({ page }) => {
  await withSmall(page, async () => {
    await openGroup(page, 'Evening')
    await act(page, 'change', 'personal_group/viewer/mine', { name: null })
    await act(page, 'redraw')
    await expect(page.getByText('Ce groupe n’est plus dans la liste.')).toBeVisible()
    await page.getByRole('button', { name: 'Voir tous les groupes' }).click()
    expect(await titles(page)).toEqual(['Favoris', 'Belgique', 'France', 'Pays inconnu'])
    expect(await page.evaluate(() => document.activeElement !== document.body)).toBe(true)
  })
})

test('from A to Z is a way of looking alone: it says so, and nothing is written', async ({ page }) => {
  await withSmall(page, async () => {
    await openGroup(page, 'Favoris')
    const order = await names(page).allTextContents()
    await act(page, 'change', 'order/viewer/favorites', { 'channel/main/b': 'B', 'channel/main/a-hd': 'C' })
    await act(page, 'redraw')
    await expect(names(page)).toHaveText(['Beta Info', 'Alpha'])
    expect(order).toHaveLength(2)
    await thumb(page).filter({ hasText: 'Ordre TV' }).click()
    await expect(sheet(page)).toContainText('Pour regarder ici seulement : la TV garde son ordre.')
    await expect(sheet(page).getByRole('button', { pressed: true })).toHaveText('Ordre TV')
    await sheet(page).getByRole('button', { name: 'De A à Z' }).click()
    await expect(names(page)).toHaveText(['Alpha', 'Beta Info'])
    await expect(thumb(page).nth(2)).toHaveText('De A à Z')
    // It holds for each group that is opened.
    await toGroups(page)
    await openGroup(page, 'France')
    await expect(names(page)).toHaveText(['Gamma', 'Gamma', 'My cartoons'])
    await thumb(page).nth(2).click()
    await sheet(page).getByRole('button', { name: 'Ordre TV' }).click()
    await toGroups(page)
    await openGroup(page, 'Favoris')
    await expect(names(page)).toHaveText(['Beta Info', 'Alpha'])
    expect(await act(page, 'asked')).toEqual([])
    expect(await act(page, 'kept')).toEqual({ 'qorvel.language': 'fr' })
  })
})

test('the list is ranked as on the TV until another ranking is chosen, which this browser keeps for that profile', async ({ page }) => {
  await withPage(page, async (address) => {
    const show = async () => {
      await act(page, 'small')
      await act(page, 'people', ['Other'])
      await act(page, 'change', 'layout/viewer', { ranking: 'theme' })
      await act(page, 'show')
    }
    await show()
    await page.getByRole('button', { name: 'Viewer' }).click()
    await expect(thumb(page).nth(2)).toHaveText('Thème')
    await thumb(page).nth(2).click()
    await sheet(page).getByRole('button', { name: 'Pays', exact: true }).click()
    expect(await titles(page)).toEqual(['Favoris', 'Evening', 'Belgique', 'France', 'Pays inconnu'])
    await page.reload()
    await page.waitForFunction(() => 'actions' in window)
    await show()
    await expect(thumb(page).nth(2)).toHaveText('Pays')
    // Which profile and which ranking: no name, no channel.
    expect(await act(page, 'kept')).toEqual({ 'qorvel.language': 'fr', 'qorvel.profile': 'viewer', 'qorvel.ranking.viewer': 'country' })
    expect(address).toBeTruthy()
  })
})

test('the site asks which profile when nobody chose or when it is gone', async ({ page }) => {
  await withSmall(page, async () => {
    const asked = page.getByRole('heading', { name: 'Quel profil ouvrir ?' })
    await expect(asked, 'there is one alone').toHaveCount(0)
    await act(page, 'people', ['Other', 'Third'])
    await act(page, 'show')
    await expect(asked).toBeVisible()
    await expect(groups(page)).toHaveCount(0)
    await expectAccessible(page, 'which profile')
    await expectToFit(page, 'which profile')
    await page.getByRole('button', { name: 'Third' }).click()
    await expect(asked).toHaveCount(0)
    expect(await titles(page)).toEqual(['Belgique', 'France', 'Pays inconnu'])
  })
})

test('a channel is looked for in the group that is open, or in all of them', async ({ page }) => {
  await withSmall(page, async () => {
    const field = page.getByRole('searchbox')
    await expect(field).toHaveCount(0)
    await thumb(page).filter({ hasText: 'Chercher' }).click()
    await expect(field).toBeFocused()
    await expect(field).toHaveAccessibleName('Chercher une chaîne')
    await page.keyboard.type('ALPHÀ')
    await expect(names(page)).toHaveText(['Alpha'])
    await expect(page.locator('main [role=status]').first()).toHaveText('1 résultat')
    // Out of its group, a channel tells where it is.
    expect(await shown(page)).toEqual([['Alpha', 'Belgique · Généralistes · FHD, HD']])
    await field.fill('zzz')
    await expect(page.getByText('Aucun résultat')).toBeVisible()
    await page.getByRole('button', { name: 'Fermer la recherche' }).click()
    await expect(field).toHaveCount(0)
    await expect(thumb(page).last()).toBeFocused()
    await expect(groups(page)).toHaveCount(5)

    await openGroup(page, 'France')
    await thumb(page).filter({ hasText: 'Chercher' }).click()
    await expect(field).toHaveAccessibleName('Chercher dans France')
    await page.keyboard.type('g')
    await expect(names(page)).toHaveText(['Gamma', 'Gamma'])
    await field.fill('alpha')
    await expect(page.getByText('Aucun résultat')).toBeVisible()
  })
})

test('with the room for it, the groups stay on the left of the channels, which all is looked for in', async ({ page }) => {
  await page.setViewportSize(computer)
  await withPage(page, async () => {
    await act(page, 'many', 3_000)
    await act(page, 'show')
    await expect(title(page)).toHaveText('Liste')
    // One is open from the start: the first that the list makes.
    await expect(group(page, 'Belgique').getByRole('link')).toHaveAttribute('aria-current', 'true')
    await expect(lines(page).first()).toBeVisible()
    await scrollTo(page, 1_000)
    await expect(group(page, 'Belgique')).toBeInViewport()
    await openGroup(page, 'France')
    expect(await scrolled(page)).toBe(0)
    await expect(group(page, 'France').getByRole('link')).toBeFocused()
    await expect(lines(page).first().locator('small')).toHaveText('Infos')
    await expect(page.getByRole('link', { name: 'Retour' })).toHaveCount(0)
    await page.goBack()
    await expect(group(page, 'Belgique').getByRole('link')).toHaveAttribute('aria-current', 'true')

    const field = page.getByRole('searchbox', { name: 'Chercher une chaîne' })
    await field.fill('fictive 21 1')
    await expect(names(page).first()).toHaveText('Fictive 21 1')
    await field.fill('')
    await expect(lines(page).nth(5)).toBeVisible()

    // As the window narrows, it is the page of that group, and nothing that was ticked is lost.
    await openGroup(page, 'France')
    await tick(page, 'Fictive 1 0')
    await page.setViewportSize({ width: 360, height: 740 })
    await expect(title(page)).toHaveText('France')
    await expect(line(page, 'Fictive 1 0').getByRole('checkbox')).toBeChecked()
    await expect(groups(page)).toHaveCount(0)
  })
})

for (const theme of ['dark', 'light'] as const) {
  for (const [size, viewport] of [['phone', { width: 360, height: 740 }], ['computer', computer]] as const) {
    test(`the list looks as validated, ${theme}, ${size}`, async ({ page }) => {
      await page.setViewportSize(viewport)
      await withPage(page, async (address) => {
        await choose(page, 'theme', theme)
        await openPage(page, address + screens.list)
        await page.reload()
        await page.waitForFunction(() => 'actions' in window)
        await act(page, 'small')
        await act(page, 'show')
        await page.evaluate(() => document.fonts.ready)
        if (size === 'phone') await expect(page).toHaveScreenshot(`groups-${theme}-${size}.png`)
        await expectAccessible(page, `the groups, ${theme}`)
        await openGroup(page, 'France')
        await tick(page, 'My cartoons')
        await page.mouse.move(0, 0)
        await expect(page).toHaveScreenshot(`channels-${theme}-${size}.png`)
        await expectAccessible(page, `the channels, ${theme}`)
      })
    })
  }
}

test('the list fits a phone in every language', async ({ page }) => {
  test.setTimeout(90_000)
  await withPage(page, async () => {
    await act(page, 'small')
    await act(page, 'missing')
    for (const language of languages) {
      await act(page, 'show', language)
      await expectToFit(page, `${language}, the groups`)
      await groups(page).nth(2).getByRole('link').click()
      await expectToFit(page, `${language}, the channels`)
      for (const at of [0, 2, 3]) {
        await thumb(page).nth(at).click()
        await expectToFit(page, `${language}, ${at}`)
        await expectAccessible(page, `${language}, ${at}`)
        if (at < 3) await page.keyboard.press('Escape')
      }
      await page.goBack()
    }
  })
})

test('a long name takes two lines at most, in a line as high as the others', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'small')
    await act(page, 'change', 'channel_meta/main/d', { name: 'Une chaîne fictive au nom assez long pour deux lignes' })
    await act(page, 'change', 'channel_meta/main/g1', { name: 'Une chaîne fictive au nom interminable, '.repeat(4) })
    await act(page, 'show')
    // Another font breaks the lines elsewhere.
    await page.evaluate(() => document.fonts.ready)
    await openGroup(page, 'France')
    const all = await lines(page).evaluateAll((all) =>
      all.map((line) => {
        const name = line.querySelector('b')!
        const box = line.getBoundingClientRect()
        const parts = [...line.querySelectorAll('b, small')].map((part) => part.getBoundingClientRect())
        return {
          text: name.textContent!,
          height: box.height,
          rows: Math.round(name.clientHeight / parseFloat(getComputedStyle(name).lineHeight)),
          isWhole: name.scrollHeight <= name.clientHeight + 1,
          isInside: parts.every(({ top, bottom }) => top >= box.top && bottom <= box.bottom),
        }
      }),
    )
    expect(all.every(({ height, isInside }) => height === 60 && isInside)).toBe(true)
    expect(all.find(({ text }) => text.includes('deux lignes'))).toMatchObject({ rows: 2, isWhole: true })
    expect(all.find(({ text }) => text.includes('interminable'))).toMatchObject({ rows: 2, isWhole: false })
    expect(all.find(({ text }) => text === 'Gamma')).toMatchObject({ rows: 1, isWhole: true })
  })
})

test('a household without a source is told that there is nothing to show', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'small', true)
    await act(page, 'show')
    await expect(page.getByText('Aucune chaîne à afficher')).toBeVisible()
    await expect(groups(page)).toHaveCount(0)
    await expect(thumb(page)).toHaveCount(0)
  })
})

test('what is known not to have come from the other devices is told above the list', async ({ page }) => {
  await withSmall(page, async () => {
    const told = page.getByText('n’est pas arrivé ici')
    await expect(told).toHaveCount(0)
    await act(page, 'missing')
    await act(page, 'show')
    await expect(told).toBeVisible()
  })
})

test('only the lines near the screen are drawn, wherever it is scrolled to', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'many', 10_000)
    await act(page, 'show')
    await openGroup(page, 'France')
    const height = await page.locator('main').evaluate((main) => main.scrollHeight)
    expect(height).toBeGreaterThan(20_000)
    for (const part of [0, 0.31, 0.5, 0.77, 1]) {
      await scrollTo(page, height * part)
      await expect
        .poll(() =>
          page.evaluate(() => {
            const { left, top, width } = document.querySelector('main')!.getBoundingClientRect()
            const bottom = document.querySelector('.list-foot')!.getBoundingClientRect().top
            const seen = [top + 30, (top + bottom) / 2, bottom - 20].map((y) => document.elementFromPoint(left + width / 2, y)?.closest('li, .cap') !== null)
            return { seen, few: document.querySelectorAll('li').length < 80 }
          }),
        )
        .toEqual({ seen: [true, true, true], few: true })
    }
    const last = lines(page).last()
    await expect(last).toBeInViewport({ ratio: 1 })
    expect(await last.evaluate((line) => [line.getAttribute('aria-posinset') === line.getAttribute('aria-setsize'), line.getBoundingClientRect().height])).toEqual([true, 60])
  })
})

test('a keyboard goes from line to line down a long group, all of it in sight', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'many', 1_500)
    await act(page, 'show')
    await group(page, 'Favoris').getByRole('checkbox').focus()
    for (let at = 0; at < 6; at++) await page.keyboard.press('Tab')
    await expect(group(page, 'France').getByRole('link')).toBeFocused()
    await page.keyboard.press('Enter')
    await expect(title(page)).toBeFocused()
    await page.keyboard.press('PageDown')
    await line(page, 'Fictive 1 0').getByRole('checkbox').focus()
    // From a box to its line, to its eye, then to the next box: none is passed over.
    for (let at = 1; at < 120; at++) {
      await page.keyboard.press('Tab')
      const place = await page.evaluate(() => {
        const [its, li] = [document.activeElement!, document.activeElement!.closest('li')]
        const { bottom } = its.getBoundingClientRect()
        return { place: Number(li?.getAttribute('aria-posinset')), isBox: its.matches('input'), isAbove: bottom <= document.querySelector('.list-foot')!.getBoundingClientRect().top + 1 }
      })
      expect(place, `after ${at}`).toEqual({ place: 1 + Math.floor(at / 3), isBox: at % 3 === 0, isAbove: true })
      expect((await focused(page))!.isSeen, `after ${at}`).toBe(true)
    }
  })
})

test('10 000 channels show in less than 2 seconds', async ({ page }, testInfo) => {
  test.setTimeout(120_000)
  await withPage(page, async () => {
    const size = await act(page, 'many', 10_000)
    const slowed = await page.context().newCDPSession(page)
    const times: Record<string, unknown> = { channels: 10_000, ...size }
    // As it comes, then with a line for each quality: the more to name and to place.
    for (const isGrouped of [1, 0]) {
      await act(page, 'change', 'layout/viewer', { group_variants: isGrouped })
      for (const at of ['the groups', 'a group'] as const) {
        await page.evaluate((hash) => void (location.hash = hash), at === 'a group' ? '#/list/country/FR' : '#/list')
        for (const rate of [1, 4]) {
          await slowed.send('Emulation.setCPUThrottlingRate', { rate })
          const all = []
          for (let turn = 0; turn < 3; turn++) all.push(await act(page, 'show'))
          times[`${isGrouped ? 'qualities as one line' : 'a line each'}, ${at}, cpu / ${rate}`] = all.map((one) => Object.fromEntries(Object.entries(one).map(([part, value]) => [part, Math.round(value)])))
          await expect((at === 'a group' ? lines(page) : groups(page)).first()).toBeVisible()
          // A phone slower than this machine is told, not judged.
          if (rate === 1) for (const { total } of all) expect(total).toBeLessThan(2_000)
        }
        await slowed.send('Emulation.setCPUThrottlingRate', { rate: 1 })
      }
    }
    const report = testInfo.outputPath('list-of-10000.json')
    writeFileSync(report, JSON.stringify(times, null, 2))
    await testInfo.attach('list-of-10000.json', { path: report, contentType: 'application/json' })
  })
})
