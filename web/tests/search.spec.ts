import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { withBuiltPage } from './built-page.ts'
import { choose, expectAccessible, expectToFit, focused, screens, test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

test.use({ locale: 'fr-BE' })

const act = actOn<Actions>()
const house = { name: 'Maison', isPublished: true, channels: ['Fictive Une', 'Télé Fictive', 'Autre Trois'] }
const main = (page: Page) => page.getByRole('main')
const field = (page: Page) => page.getByRole('searchbox')
const status = (page: Page) => main(page).locator('p[role=status]')
const lines = (page: Page) => page.locator('.hidden li')
const said = (page: Page) => lines(page).locator('span').evaluateAll((all) => all.map((one) => [...one.children].map((part) => part.textContent)))
const places = (page: Page) => page.locator('.found li')
const told = (page: Page) => page.locator('.told')
const showAgain = (page: Page, name: string) => lines(page).getByRole('button', { name: new RegExp(`éafficher.* ${name}`) })
const hide = (page: Page, items: string[]) => act(page, 'write', items.map((element) => ({ record: 'hidden/viewer', element, isIn: true })))

const withVault = (page: Page, hidden: string[], use: (address: string) => Promise<void>) =>
  withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, `${address}${screens.list}/country/BE`)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [house] })
    await act(page, 'openLists')
    await expect(page.locator('.lines li b')).toHaveText(house.channels)
    await hide(page, hidden)
    await openSearch(page, address)
    await use(address)
  })
/** As a first visit would: what was written since is read. */
const openSearch = async (page: Page, address: string) => {
  await page.goto('about:blank')
  await openPage(page, address + screens.search)
}

test('a hidden channel is found by its name, shown again, and hidden anew by taking that back', async ({ page }) => {
  await withVault(page, ['channel/s0/1', 'channel/s0/2'], async () => {
    await expect(status(page)).toHaveText('')
    // As the app looks for it: without the accents, each word by its beginning.
    await field(page).fill('FIC tele')
    await expect(status(page)).toHaveText('1 résultat')
    await expect.poll(() => said(page)).toEqual([['Télé Fictive', 'Masqué · Chaîne']])
    await showAgain(page, 'Télé Fictive').click()
    await expect(told(page)).toContainText('Réaffiché : Télé Fictive')
    // It shows from then on: the search leads to it.
    await expect(places(page)).toHaveText(['Télé FictiveBelgique · Infos'])
    await expect(lines(page)).toHaveCount(0)
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect(told(page)).toHaveText('Annulé')
    await expect.poll(() => said(page)).toEqual([['Télé Fictive', 'Masqué · Chaîne']])

    await field(page).fill('ictive')
    await expect(status(page)).toHaveText('Aucun résultat')
    await field(page).fill(' ')
    await expect(status(page)).toHaveText('')
    await expect(lines(page)).toHaveCount(0)
  })
})

test('a channel that its country and its group take away says so, and comes back with them', async ({ page }) => {
  await withVault(page, ['country/BE', 'group/s0/g', 'channel/s0/2'], async () => {
    await field(page).fill('fictive')
    await expect.poll(() => said(page)).toEqual([
      ['Fictive Une', 'Chaîne masquée par : Groupe (Groupe), Belgique (Pays)'],
      ['Télé Fictive', 'Chaîne masquée par : Groupe (Groupe), Belgique (Pays)'],
    ])
    await field(page).fill('belg')
    await expect.poll(() => said(page)).toEqual([['Belgique', 'Masqué · Pays']])
    await field(page).fill('une')
    await expect(lines(page).getByRole('button')).toHaveText('Tout réafficher')
    await showAgain(page, 'Fictive Une').click()
    await expect(told(page)).toContainText('Réaffiché : Groupe, Belgique')
    await expect(lines(page)).toHaveCount(0)
    expect(await act(page, 'hiddenItems')).toEqual(['channel/s0/2'])
    await told(page).getByRole('button', { name: 'Annuler' }).click()
    await expect.poll(() => said(page)).toEqual([['Fictive Une', 'Chaîne masquée par : Groupe (Groupe), Belgique (Pays)']])
    expect((await act(page, 'hiddenItems')).sort()).toEqual(['channel/s0/2', 'country/BE', 'group/s0/g'])
  })
})

test('what is adult is not found, nor counted, nor what nobody knows the name of', async ({ page }) => {
  await withVault(page, ['channel/s0/1', 'channel/s0/late', 'channel/s0/lost', 'group/away/9'], async (address) => {
    const names = { 'channel_meta/s0/late': 'XXX Fictive', 'channel_meta/s0/lost': 'Fictive Perdue' }
    await act(page, 'write', Object.entries(names).map(([record, value]) => ({ record, field: 'delivered_name', value })))
    await openSearch(page, address)
    await field(page).fill('fictive')
    await expect(status(page)).toHaveText('2 résultats')
    await expect(places(page).locator('b')).toHaveText(['Fictive Une'])
    await expect.poll(() => said(page)).toEqual([['Télé Fictive', 'Masqué · Chaîne']])
    for (const typed of ['xxx', 'perdue', 'inconnu', 'sans nom']) {
      await field(page).fill(typed)
      await expect(status(page), typed).toHaveText('Aucun résultat')
    }
  })
})

test('a name that begins with the first word comes before the others', async ({ page }) => {
  // Hidden in the other order.
  await withVault(page, ['channel/s0/1', 'channel/s0/0'], async () => {
    await field(page).fill('fictive')
    await expect.poll(() => said(page)).toEqual([
      ['Fictive Une', 'Masqué · Chaîne'],
      ['Télé Fictive', 'Masqué · Chaîne'],
    ])
  })
})

test('no more of them are listed than anybody reads, and it says so', async ({ page }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, `${address}${screens.list}/country/BE`)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [{ ...house, channels: Array.from({ length: 51 }, (_, at) => `Fictive ${at + 1}`) }] })
    await act(page, 'openLists')
    await expect(page.locator('.lines li b').first()).toBeVisible()
    await hide(page, ['country/BE'])
    await openSearch(page, address)
    await field(page).fill('fictive')
    await expect(status(page)).toHaveText('51 résultats')
    await expect(lines(page)).toHaveCount(50)
    await expect(main(page)).toContainText('Seuls les 50 premiers')
    await field(page).fill('fictive 51')
    await expect(lines(page)).toHaveCount(1)
    await expect(main(page)).not.toContainText('Seuls les')
  })
})

test('the first letter does not wait for a list of 10 000 channels to be read', async ({ page }) => {
  test.setTimeout(120_000)
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, `${address}${screens.list}/country/BE`)
    await act(page, 'join', { wrote: { tv: 1 }, sources: [{ ...house, channels: Array.from({ length: 10_000 }, (_, at) => `Fictive ${at + 1}`) }] })
    await act(page, 'openLists')
    await expect(page.locator('.lines li b').first()).toBeVisible({ timeout: 30_000 })
    await hide(page, ['country/BE'])
    await openSearch(page, address)
    await expect(field(page)).toBeVisible()
    // Read while nobody types yet.
    await page.waitForTimeout(3_000)
    // As a phone is.
    const slowed = await page.context().newCDPSession(page)
    await slowed.send('Emulation.setCPUThrottlingRate', { rate: 4 })
    const millis = await field(page).evaluate(async (its: HTMLInputElement) => {
      const from = performance.now()
      its.value = 'f'
      its.dispatchEvent(new Event('input', { bubbles: true }))
      await new Promise((drawn) => requestAnimationFrame(() => setTimeout(drawn)))
      return performance.now() - from
    })
    await expect(lines(page)).toHaveCount(50)
    expect(millis).toBeLessThan(200)
  })
})

test('the keyboard goes on after each gesture, and it fits in the five languages', async ({ page }) => {
  await withVault(page, ['channel/s0/0', 'country/BE'], async (address) => {
    await field(page).fill('fictive')
    await expect(lines(page)).toHaveCount(2)
    await expectAccessible(page, 'the search')
    await showAgain(page, 'Fictive Une').focus()
    await page.keyboard.press('Enter')
    await expect(told(page)).toContainText('Réaffiché : Fictive Une')
    expect(await focused(page)).toMatchObject({ isSeen: true })
    // Never nowhere, not even while it is being taken back: its button goes away at once.
    const wasNowhere = await told(page).getByRole('button', { name: 'Annuler' }).evaluate(async (button: HTMLElement) => {
      button.focus()
      button.click()
      let isLost = false
      for (let frames = 0; frames < 30; frames++) {
        await new Promise(requestAnimationFrame)
        isLost ||= document.activeElement === document.body
      }
      return isLost
    })
    expect(wasNowhere).toBe(false)
    await expect(lines(page)).toHaveCount(2)
    // Its own hiding first, then that of its country.
    for (const [about, action] of [['Masqué · Chaîne', 'Réafficher'], ['Chaîne masquée par : Belgique (Pays)', 'Réafficher le pays']] as const) {
      await expect.poll(async () => (await said(page))[0]).toEqual(['Fictive Une', about])
      await expect(lines(page).first().getByRole('button')).toHaveText(action)
      await showAgain(page, 'Fictive Une').focus()
      await page.keyboard.press('Enter')
    }
    await expect(lines(page)).toHaveCount(0)
    await expect(status(page)).toBeFocused()

    await hide(page, ['channel/s0/1', 'country/BE', 'group/s0/g'])
    for (const language of languages) {
      await choose(page, 'language', language)
      await openSearch(page, address)
      await field(page).fill('fictive')
      await expect(lines(page)).toHaveCount(2)
      await expectToFit(page, `the search, ${language}`)
    }
  })
})

test('a child finds what is hidden from it, and does not show it again', async ({ page }) => {
  await withVault(page, ['channel/s0/0'], async (address) => {
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await openSearch(page, address)
    await field(page).fill('fictive')
    await expect.poll(() => said(page)).toEqual([['Fictive Une', 'Masqué · Chaîne']])
    await expect(main(page)).toContainText('donnez un code PIN')
    await expect(page.locator('.hidden').getByRole('button')).toHaveCount(0)
  })
})

const inPlaylist = (page: Page, channel: string) =>
  act(page, 'write', [
    { record: 'playlist/viewer/0123456789abcdef0123456789abcdef', field: 'name', value: 'Du soir' },
    { record: 'playlist/viewer/0123456789abcdef0123456789abcdef', element: channel, isIn: true },
  ])
test('a channel of a hidden country that a playlist holds is found, with what hides it from the list', async ({ page }) => {
  await withVault(page, ['country/BE'], async (address) => {
    await inPlaylist(page, 'channel/s0/0')
    await openSearch(page, address)
    await field(page).fill('une')
    await expect.poll(() => said(page)).toEqual([['Fictive Une', 'Chaîne masquée par : Belgique (Pays)']])
    await field(page).fill('soir')
    await expect(places(page)).toHaveText(['Du soir1 chaîne'])
  })
})

test('a child is not told the name of a channel that its profile hides with its country, but for those of its playlists', async ({ page }) => {
  await withVault(page, ['country/BE'], async (address) => {
    await act(page, 'write', [{ record: 'profile/viewer', field: 'is_child', value: 1 }])
    await inPlaylist(page, 'channel/s0/1')
    await openSearch(page, address)
    await field(page).fill('fictive')
    await expect.poll(() => said(page)).toEqual([['Télé Fictive', 'Chaîne masquée par : Belgique (Pays)']])
    await expect(page.locator('.hidden').getByRole('button')).toHaveCount(0)
  })
})

test('without a vault, the search is what it was', async ({ page }) => {
  await withBuiltPage(page, 'tests/vault', async (address) => {
    await openPage(page, address + screens.search)
    await field(page).fill('fictive')
    await expect(main(page)).toHaveText('Aucun résultat')
  })
})

for (const theme of ['dark', 'light'] as const) {
  test(`the search looks as validated, ${theme}`, async ({ page }) => {
    await withVault(page, ['country/BE', 'channel/s0/0'], async (address) => {
      await choose(page, 'theme', theme)
      await openSearch(page, address)
      await field(page).fill('fictive')
      await expect(lines(page)).toHaveCount(2)
      await page.evaluate(() => document.fonts.ready)
      await expect(page).toHaveScreenshot(`vault-search-${theme}.png`, { caret: 'hide' })
      await expectAccessible(page, theme)
    })
  })
}
