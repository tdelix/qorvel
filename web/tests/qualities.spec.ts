import { pbkdf2Sync } from 'node:crypto'
import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { bar, does, entries, line, lines, names, openGroup, openLine, pick, sheet, thumb, tick, told, undo } from './list/in-page.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

// The qualities of a channel, in one line as on the TV. Fictive channels only.

test.use({ locale: 'fr-BE', timezoneId: 'Europe/Brussels' })

const act = actOn<Actions>()
type Channel = Extract<Parameters<Actions['deposit']>[0][number], object>
const quality = (mark: string, rank: number, more: Partial<Channel> = {}): Channel => ({ name: `BE: Fictive Alpha ${mark}`, shown: 'Fictive Alpha', under: mark, line: 'BE alpha', quality: mark, rank, ...more })
const alpha = [quality('4K', 0), quality('FHD', 2), quality('HD', 4)]
const beta: Channel = { name: 'Fictive Beta', under: 'beta' }
const house = { name: 'Maison', isPublished: true, channels: [...alpha, beta] }
type Change = Parameters<Actions['write']>[0][number]
const say = (record: string, fields: Record<string, string | number | null>): Change[] => Object.entries(fields).map(([field, value]) => ({ record, field, value }))
const id = (key: string, source = 's0') => `channel/${source}/${key}`
const meta = (page: Page, key: string) => act(page, 'fieldsOf', `channel_meta/s0/${key}`)

const abouts = async (page: Page) => lines(page).evaluateAll((all) => all.map((one) => [one.querySelector('b')!.textContent, one.querySelector('small')?.textContent ?? null]))
/** The lines of the group of Belgium, as the devices make them of what this browser wrote. */
const onTv = async (page: Page) => {
  const { groups, channels } = await act(page, 'shown', 'viewer')
  return groups['country']!.find(({ id }) => id === 'country/BE')!.channels.map((id) => channels[id]!.qualities)
}
const whole = [[id('4K'), id('FHD'), id('HD')], []]
const openQualities = async (page: Page, at = 0) => {
  await openLine(page, 'Fictive Alpha', at)
  await sheet(page).getByRole('button', { name: /^Qualités/ }).click()
}
const show = async (page: Page, name: string) => {
  await thumb(page).first().click()
  await sheet(page).getByRole('button', { name, exact: true }).click()
}

/** Another visit of this browser, on the channels of Belgium. */
const visit = async (page: Page, address: string) => {
  await page.goto('about:blank')
  await openPage(page, address + screens.list)
  await act(page, 'openLists')
  await openGroup(page, 'Belgique')
}
const be = (page: Page, id: string) => page.evaluate((id) => [localStorage, sessionStorage].forEach((kept) => kept.setItem('qorvel.profile', id)), id)

const withAlpha = (page: Page, use: (address: string) => Promise<void>, sources: (typeof house)[] = [house], changes: Change[] = []) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    // From the start, unless another one was chosen since: which one to open would be asked for.
    await page.addInitScript(() => {
      if (location.protocol !== 'about:') localStorage.setItem('qorvel.profile', localStorage.getItem('qorvel.profile') ?? 'viewer')
    })
    await openPage(page, address + screens.list)
    await act(page, 'join', { wrote: { tv: 1 }, sources })
    if (changes.length > 0) await act(page, 'write', changes)
    // What the storage has is in the memory of this page alone: the next visits have what it keeps.
    await act(page, 'openLists')
    await expect(page.locator('.groups li').first()).toBeVisible()
    await visit(page, address)
    await use(address)
  })

test('a line tells its qualities, and which is played first', async ({ page }) => {
  await withAlpha(page, async () => {
    expect(await abouts(page)).toEqual([['Fictive Alpha', '4K, FHD, HD'], ['Fictive Beta', null]])
    expect(await onTv(page)).toEqual(whole)
    await openLine(page, 'Fictive Beta')
    expect((await entries(page)).join()).not.toMatch(/ualité/)
    await page.keyboard.press('Escape')
    await openQualities(page)
    await expect(sheet(page)).toHaveAccessibleName('Fictive Alpha')
    expect(await entries(page)).toEqual(['Séparer 4KBE: Fictive Alpha 4K · Lue en premier', 'Séparer FHDBE: Fictive Alpha FHD', 'Séparer HDBE: Fictive Alpha HD'])
    await expect(sheet(page)).toContainText('pour tous les profils')
    // Nothing is made by looking.
    await sheet(page).getByRole('button', { name: 'Annuler' }).click()
    expect(await meta(page, '4K')).toEqual({})
  })
})

test('a quality is separated, which every device follows, and that is taken back', async ({ page }) => {
  await withAlpha(page, async () => {
    await openQualities(page)
    await pick(page, 'Séparer 4K')
    await expect(told(page)).toContainText('« BE: Fictive Alpha 4K » a sa propre ligne.')
    expect(await abouts(page)).toEqual([['Fictive Alpha', '4K'], ['Fictive Alpha', 'FHD, HD'], ['Fictive Beta', null]])
    expect(await meta(page, '4K')).toEqual({ delivered_name: 'BE: Fictive Alpha 4K', variant_alone: 1 })
    expect(await meta(page, 'FHD')).toEqual({})
    expect(await onTv(page)).toEqual([[], [id('FHD'), id('HD')], []])
    await undo(page).click()
    await expect(lines(page)).toHaveCount(2)
    expect(await onTv(page)).toEqual(whole)
  })
})

test('one that is separated goes back from its own menu, or from that of the line it left', async ({ page }) => {
  await withAlpha(page, async () => {
    expect(await abouts(page)).toEqual([['Fictive Alpha', '4K'], ['Fictive Alpha', 'FHD'], ['Fictive Alpha', 'HD'], ['Fictive Beta', null]])
    await openLine(page, 'Fictive Alpha')
    expect(await entries(page)).toContain('Regrouper avec ses autres qualités')
    await pick(page, 'Regrouper avec ses autres qualités')
    await expect(told(page)).toContainText('« Fictive Alpha » est regroupée avec ses autres qualités.')
    expect(await abouts(page)).toEqual([['Fictive Alpha', '4K, FHD'], ['Fictive Alpha', 'HD'], ['Fictive Beta', null]])

    await openQualities(page)
    await expect(sheet(page).getByRole('heading', { name: 'Séparées' })).toBeVisible()
    await pick(page, 'Regrouper HD')
    await expect(lines(page)).toHaveCount(2)
    expect(await onTv(page)).toEqual(whole)
    expect((await meta(page, 'HD'))['variant_alone']).toBeNull()
  }, [house], [...say('channel_meta/s0/4K', { variant_alone: 1 }), ...say('channel_meta/s0/HD', { variant_alone: 1 })])
})

test('a line that is left with one quality still has the others to put back', async ({ page }) => {
  await withAlpha(page, async () => {
    await openQualities(page, 1)
    expect(await entries(page)).toEqual(['Regrouper 4KBE: Fictive Alpha 4K', 'Regrouper HDBE: Fictive Alpha HD'])
  }, [house], [...say('channel_meta/s0/4K', { variant_alone: 1 }), ...say('channel_meta/s0/HD', { variant_alone: 1 })])
})

test('what is done to a line is done to all of its qualities', async ({ page }) => {
  await withAlpha(page, async () => {
    await tick(page, 'Fictive Alpha')
    await expect(bar(page).getByRole('status')).toHaveText('1 chaîne cochée')
    await does(page, 'Masquer').click()
    await expect(lines(page)).toHaveCount(1)
    expect([...(await act(page, 'hiddenItems'))].sort()).toEqual([id('4K'), id('FHD'), id('HD')])
    await show(page, 'Masquées')
    expect(await abouts(page)).toEqual([['Fictive Alpha', expect.stringContaining('4K, FHD, HD')]])
    await line(page, 'Fictive Alpha').locator('.eye').click()
    await expect.poll(() => act(page, 'hiddenItems')).toEqual([])
    await show(page, 'Affichées')

    await openLine(page, 'Fictive Alpha')
    await pick(page, 'Renommer')
    await page.getByRole('textbox').fill('Fictive Omega')
    await page.keyboard.press('Enter')
    await expect(names(page).first()).toHaveText('Fictive Omega')
    expect(await Promise.all(['4K', 'FHD', 'HD'].map(async (key) => (await meta(page, key))['name']))).toEqual(['Fictive Omega', 'Fictive Omega', 'Fictive Omega'])

    // As the TV does, by the first quality alone: the line follows whichever plays.
    await openLine(page, 'Fictive Omega')
    await pick(page, 'Ajouter aux favoris')
    await expect(told(page)).toContainText('favoris')
    expect(await act(page, 'elements', 'favorites/viewer')).toEqual([id('4K')])

    await tick(page, 'Fictive Omega')
    await does(page, 'Déplacer').click()
    await sheet(page).getByRole('button', { name: /^À la fin/ }).click()
    await expect(names(page)).toHaveText([/^Fictive Beta/, /^Fictive Omega/])
    expect(await onTv(page)).toEqual([[], whole[0]])
    expect(await abouts(page)).toContainEqual([expect.stringContaining('Fictive Omega'), '4K, FHD, HD'])
  })
})

test('a quality that is hidden alone leaves its line, and is found among what is hidden', async ({ page }) => {
  await withAlpha(page, async () => {
    expect(await abouts(page)).toEqual([['Fictive Alpha', 'FHD, HD'], ['Fictive Beta', null]])
    expect(await onTv(page)).toEqual([[id('FHD'), id('HD')], []])
    await show(page, 'Masquées')
    expect(await abouts(page)).toEqual([['Fictive Alpha', expect.stringContaining('4K')]])
    await line(page, 'Fictive Alpha').locator('.eye').click()
    await show(page, 'Affichées')
    await expect.poll(() => abouts(page)).toEqual([['Fictive Alpha', '4K, FHD, HD'], ['Fictive Beta', null]])
  }, [house], [{ record: 'hidden/viewer', element: id('4K'), isIn: true }])
})

test('a channel that two sources have is two lines, as on the TV', async ({ page }) => {
  const cabin = { name: 'Chalet', isPublished: true, channels: [quality('HD', 4), quality('SD', 8)] }
  await withAlpha(page, async () => {
    expect(await abouts(page)).toEqual([['Fictive Alpha', '4K, FHD, HD'], ['Fictive Beta', null], ['Fictive Alpha', 'HD, SD']])
    expect(await onTv(page)).toEqual([...whole, [id('HD', 's1'), id('SD', 's1')]])
    await openQualities(page, 1)
    expect(await entries(page)).toEqual(['Séparer HDBE: Fictive Alpha HD · Lue en premier', 'Séparer SDBE: Fictive Alpha SD'])
  }, [house, cabin])
})

test('what another device separated meanwhile is not separated twice', async ({ page }) => {
  await withAlpha(page, async () => {
    await openQualities(page)
    await act(page, 'write', say('channel_meta/s0/4K', { variant_alone: 1 }))
    await pick(page, 'Séparer 4K')
    await expect(told(page)).toContainText('la liste a changé entre-temps')
    await expect(undo(page)).toHaveCount(0)
  })
})

/** The one that is in the group of its provider alone takes its theme from the others: without them it has none. */
const sport = [quality('4K', 0, { theme: undefined }), quality('FHD', 2, { theme: 'sport' }), quality('HD', 4, { theme: 'sport' })]
const hides = (item: string): Change[] => [{ record: 'hidden/viewer', element: item, isIn: true }]

test('a quality that is separated into a group that is hidden is said to be there', async ({ page }) => {
  await withAlpha(page, async () => {
    expect(await abouts(page)).toEqual([['Fictive Alpha', '4K, FHD, HD'], ['Fictive Beta', null]])
    await openQualities(page)
    await pick(page, 'Séparer 4K')
    await expect(told(page)).toContainText('« BE: Fictive Alpha 4K » est séparée, mais masquée avec Autres.')
    expect(await abouts(page)).toEqual([['Fictive Alpha', 'FHD, HD'], ['Fictive Beta', null]])
    await undo(page).click()
    await expect.poll(() => abouts(page)).toEqual([['Fictive Alpha', '4K, FHD, HD'], ['Fictive Beta', null]])
  }, [{ ...house, channels: [...sport, { ...beta, theme: 'news' }] }], hides('theme/other'))
})

test('so are those that it leaves, when they had their theme from it', async ({ page }) => {
  await withAlpha(page, async () => {
    await openQualities(page)
    await pick(page, 'Séparer 4K')
    await expect(told(page)).toContainText('« BE: Fictive Alpha 4K » a sa propre ligne. Ses autres qualités sont masquées avec Autres.')
    expect(await abouts(page)).toEqual([['Fictive Alpha', null], ['Fictive Beta', null]])
  }, [{ ...house, channels: [quality('4K', 0, { theme: 'sport' }), quality('FHD', 2, { theme: undefined }), { ...beta, theme: 'news' }] }], hides('theme/other'))
})

test('a line whose first quality changed since is not changed in part', async ({ page }) => {
  await withAlpha(page, async () => {
    expect((await abouts(page))[0]).toEqual(['Fictive Alpha', 'FHD, HD'])
    await openLine(page, 'Fictive Alpha')
    // Another device shows the one that is played first again.
    await act(page, 'write', [{ record: 'hidden/viewer', element: id('4K'), isIn: false }])
    await sheet(page).getByRole('button', { name: 'Masquer…' }).click()
    await pick(page, 'Masquer Fictive Alpha')
    await expect(told(page)).toContainText('la liste a changé entre-temps')
    expect(await act(page, 'hiddenItems')).toEqual([])
    expect((await abouts(page))[0]).toEqual(['Fictive Alpha', '4K, FHD, HD'])
  }, [house], hides(id('4K')))
})

test('one that has nothing left to go back with is not offered to', async ({ page }) => {
  await withAlpha(page, async () => {
    await openLine(page, 'Fictive Alpha')
    expect((await entries(page)).join()).not.toMatch(/Regrouper|Qualités/)
  }, [house], [...say('channel_meta/s0/4K', { variant_alone: 1 }), ...hides(id('FHD')), ...hides(id('HD'))])
})

const salt = '000102030405060708090a0b0c0d0e0f'
const child = (pin: string) => say('profile/child', { name: 'Petit', is_child: 1, created_at: 2, pin_hash: pbkdf2Sync(pin, Buffer.from(salt, 'hex'), 10_000, 32, 'sha256').toString('hex'), pin_salt: salt })
const asked = (page: Page) => page.getByRole('dialog', { name: 'Donnez un code PIN' })

test('in a household with a child, separating waits for the PIN, and a child is not offered it', async ({ page }) => {
  await withAlpha(page, async (address) => {
    await openQualities(page)
    await pick(page, 'Séparer 4K')
    await asked(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(lines(page)).toHaveCount(2)
    expect(await meta(page, '4K')).toEqual({})

    await be(page, 'child')
    await visit(page, address)
    expect((await abouts(page))[0]).toEqual(['Fictive Alpha', '4K, FHD, HD'])
    await openLine(page, 'Fictive Alpha')
    expect((await entries(page)).join()).not.toMatch(/ualité/)
    await page.keyboard.press('Escape')

    await be(page, 'viewer')
    await visit(page, address)
    await openQualities(page)
    await pick(page, 'Séparer 4K')
    await asked(page).getByLabel('Code PIN', { exact: true }).fill('2468')
    await asked(page).getByRole('button', { name: 'Valider' }).click()
    await expect(lines(page)).toHaveCount(3)
    expect((await meta(page, '4K'))['variant_alone']).toBe(1)
  }, [house], child('2468'))
})

test('the qualities are gone through with the keyboard, which goes on from the line', async ({ page }) => {
  await withAlpha(page, async () => {
    await line(page, 'Fictive Alpha').locator('.open').focus()
    await page.keyboard.press('Enter')
    await sheet(page).getByRole('button', { name: /^Qualités/ }).focus()
    await page.keyboard.press('Enter')
    await expect(sheet(page).getByRole('button', { name: 'Séparer 4K' })).toBeFocused()
    await expectAccessible(page, 'the qualities')
    // Back to the menu, on the entry that led there.
    await page.keyboard.press('Escape')
    await expect(sheet(page).getByRole('button', { name: /^Qualités/ })).toBeFocused()
    await page.keyboard.press('Enter')
    await page.keyboard.press('Enter')
    await expect(lines(page)).toHaveCount(3)
    expect(await focused(page)).toMatchObject({ isSeen: true })
    await expect(line(page, 'Fictive Alpha').locator('.open')).toBeFocused()
  })
})

const wide = { width: 1280, height: 800 }
const long = [...alpha, quality('4K HEVC', 1), quality('FHD HEVC', 3), quality('SD', 8), beta]
test('the qualities fit a phone in every language, and large texts', async ({ page }) => {
  test.setTimeout(120_000)
  await withAlpha(page, async (address) => {
    expect((await abouts(page))[1]).toEqual(['Fictive Alpha', '4K HEVC, FHD +3'])
    for (const language of languages) {
      await choose(page, 'language', language)
      await page.goto('about:blank')
      await openPage(page, address + screens.list)
      await act(page, 'openLists')
      await page.locator('.groups li').first().getByRole('link').click()
      await expect(lines(page).first()).toBeVisible()
      await expectToFit(page, `${language}, the lines`)
      await lines(page).nth(1).locator('.open').click()
      await expectToFit(page, `${language}, the menu`)
      await sheet(page).locator('.menu button:has(small)').click()
      await expect(sheet(page).locator('h3')).toHaveCount(1)
      await expectToFit(page, `${language}, the qualities`)
      await page.keyboard.press('Escape')
      await page.keyboard.press('Escape')
    }
  }, [{ ...house, channels: long }], say('channel_meta/s0/4K', { variant_alone: 1 }))
})

for (const theme of ['dark', 'light'] as const) {
  for (const [size, viewport] of [['phone', { width: 360, height: 740 }], ['computer', wide]] as const) {
    test(`the qualities look as validated, ${theme}, ${size}`, async ({ page }) => {
      await page.setViewportSize(viewport)
      await withAlpha(page, async (address) => {
        await choose(page, 'theme', theme)
        await visit(page, address)
        await page.evaluate(() => document.fonts.ready)
        await page.mouse.move(0, 0)
        await expect(page).toHaveScreenshot(`qualities-list-${theme}-${size}.png`)
        await expectAccessible(page, `the lines, ${theme}`)
        await openLine(page, 'Fictive Alpha')
        await page.mouse.move(0, 0)
        await expect(page).toHaveScreenshot(`qualities-menu-${theme}-${size}.png`)
        await sheet(page).getByRole('button', { name: /^Qualités/ }).click()
        await page.mouse.move(0, 0)
        await expect(page).toHaveScreenshot(`qualities-sheet-${theme}-${size}.png`)
        await expectAccessible(page, `the sheet, ${theme}`)
      }, [house], say('channel_meta/s0/HD', { variant_alone: 1 }))
    })
  }
}
