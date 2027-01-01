import AxeBuilder from '@axe-core/playwright'
import { expect, test as base, type Page } from '@playwright/test'
import type { Screen } from '../src/navigation.ts'

/** Every screen by its address. One missing here does not compile, so that no screen escapes the checks below. */
export const screens: Record<Screen, string> = {
  home: '/#/',
  pair: '/#/pair',
  words: '/#/pair/words',
  news: '/#/news',
  list: '/#/list',
  search: '/#/search',
  manage: '/#/manage',
  sources: '/#/manage/sources',
  addSource: '/#/manage/sources/add',
  source: '/#/manage/sources/',
  editSource: '/#/manage/sources/edit/',
  playlists: '/#/manage/playlists',
  devices: '/#/manage/devices',
  device: '/#/manage/devices/',
  remote: '/#/manage/devices/remote/',
  copyDevice: '/#/manage/devices/copy/',
  vault: '/#/manage/vault',
  importBackup: '/#/manage/vault/import',
  newCode: '/#/manage/vault/code',
  profiles: '/#/manage/profiles',
  profile: '/#/manage/profiles/',
  settings: '/#/manage/settings',
  profileSettings: '/#/manage/settings/profile',
  hidden: '/#/manage/hidden',
}

/** Kept by the browser, so that it holds for the next page opened. */
export async function choose(page: Page, name: 'theme' | 'language', value: string): Promise<void> {
  await page.evaluate(([key, chosen]) => localStorage.setItem(`qorvel.${key}`, chosen), [name, value] as const)
}

export const screenNames = Object.keys(screens) as Screen[]

/** A test that also fails when its page writes an error or a warning in the console. */
export const test = base.extend<{ expectedProblem: RegExp | null; quietConsole: void }>({
  /** What the browser itself writes when a test takes something away from the page. */
  expectedProblem: [null, { option: true }],
  quietConsole: [
    async ({ page, expectedProblem }, use) => {
      const problems: string[] = []
      page.on('console', (message) => {
        if (message.type() === 'error' || message.type() === 'warning') problems.push(message.text())
      })
      page.on('pageerror', (error) => problems.push(error.message))
      await use()
      expect(problems.filter((problem) => !expectedProblem?.test(problem))).toEqual([])
    },
    { auto: true },
  ],
})

/** Opens a screen as a first visit would, and waits until it is drawn with its own font. */
export async function open(page: Page, address: string): Promise<void> {
  await page.goto('about:blank')
  await page.goto(address)
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  await page.evaluate(() => document.fonts.ready)
}

/** Opens a screen by its name and waits until it no longer changes by itself. */
export async function openScreen(page: Page, name: Screen): Promise<void> {
  await open(page, screens[name])
  // What is shown of the vault, or that there is none, is known once the browser has read it.
  if (name !== 'search') await expect(page.getByRole('main')).not.toBeEmpty()
  // No test but those of the camera has one: the short code takes its place.
  if (name === 'pair') await expect(page.locator('#short-code')).toBeVisible()
}

/**
 * On the phone of the tests, on the narrowest there are and on a tablet, then with the page twice as large and with the texts alone twice as large: nothing wider than
 * the screen, no text cut, no target under 48 px.
 */
export async function expectToFit(page: Page, where: string): Promise<void> {
  const phone = page.viewportSize()!
  for (const width of [phone.width, 320, 768, 195]) {
    await page.setViewportSize({ ...phone, width })
    await expectNothingCut(page, `${where}, ${width} px`)
  }
  await page.setViewportSize(phone)
  const enlarge = (size: string) => page.evaluate((size) => void (document.documentElement.style.fontSize = size), size)
  await enlarge('200%')
  await expectNothingCut(page, `${where}, large texts`)
  await enlarge('')
}

async function expectNothingCut(page: Page, where: string): Promise<void> {
  const found = await page.evaluate(() => {
    const shown = [...document.querySelectorAll<HTMLElement>('body, body *')].filter((element) => element.checkVisibility() && !element.matches('.heard'))
    const name = (element: Element) => element.outerHTML.slice(0, 120)
    const isWide = (element: Element) => {
      // Those are gone through sideways.
      if (element.matches('.jumps *')) return false
      const { left, right, width } = element.getBoundingClientRect()
      return width > 0 && (left < -1 || right > document.documentElement.clientWidth + 1)
    }
    const isLarge = innerWidth < 320 || document.documentElement.style.fontSize !== ''
    const isCut = (element: HTMLElement) => {
      // A channel has one line, whose end may be missing in large texts.
      if (isLarge && element.matches(':is(.channels, .lines) .row *')) return false
      // As that of what is told of one that does not show, on the narrowest phones.
      if (innerWidth < 360 && element.matches('.lines [data-off] small')) return false
      if (element instanceof HTMLInputElement && element.placeholder && !element.value) {
        // On the narrowest phones, or in large texts, the example in the field may be cut: the field has its own name.
        if (innerWidth < 360 || isLarge) return false
        // Only a value has a width that can be read.
        element.value = element.placeholder
        const cut = element.scrollWidth > element.clientWidth
        element.value = ''
        return cut
      }
      const hasText = [...element.childNodes].some((node) => node.nodeType === Node.TEXT_NODE && node.textContent?.trim())
      return hasText && getComputedStyle(element).display !== 'inline' && (element.scrollWidth > element.clientWidth || (getComputedStyle(element).overflowY !== 'visible' && element.scrollHeight > element.clientHeight + 2))
    }
    const isSmall = (element: HTMLElement) => element.matches('a, button, input, textarea') && (element.offsetWidth < 48 || element.offsetHeight < 48)
    // A line of the list has the height that its place is reckoned with, whatever is in it.
    const isLow = (element: HTMLElement) => element.matches(':is(.channels, .lines) .row') && element.scrollHeight > element.clientHeight + 1
    return {
      page: Math.max(0, document.documentElement.scrollWidth - document.documentElement.clientWidth),
      wide: shown.filter(isWide).map(name),
      cut: shown.filter((element) => isCut(element) || isLow(element)).map(name),
      small: shown.filter(isSmall).map(name),
    }
  })
  expect(found, where).toEqual({ page: 0, wide: [], cut: [], small: [] })
}

/** No violation of the rules axe runs by default: WCAG levels A and AA, and more. The size of targets, not among them, is checked above. */
export async function expectAccessible(page: Page, where: string): Promise<void> {
  const { violations } = await new AxeBuilder({ page }).analyze()
  expect(violations.map((violation) => violation.id), where).toEqual([])
}

/** What has the focus, and whether someone looking at the screen can tell. */
export const focused = (page: Page) =>
  page.evaluate(() => {
    const element = document.activeElement
    if (!element || element === document.body) return null
    const { outlineStyle, outlineWidth } = getComputedStyle(element)
    const { left, top, right, bottom } = element.getBoundingClientRect()
    return {
      name: element.getAttribute('aria-label') ?? element.textContent,
      isSeen: outlineStyle !== 'none' && parseFloat(outlineWidth) >= 2 && left >= 0 && top >= 0 && right <= innerWidth && bottom <= innerHeight,
    }
  })

/** From where the focus is, Tab goes through every action of the page, in its order, and each can be told by the eye. */
export async function expectReached(page: Page, where: string): Promise<void> {
  /** The place of the focus among the actions, and how many they are: what the page writes between them meanwhile does not count. */
  const place = () =>
    page.evaluate(() => {
      const actions = [...document.querySelectorAll('a, button, input, select, textarea, [tabindex="0"]')].filter((element) => element.checkVisibility())
      return { at: actions.indexOf(document.activeElement!), of: actions.length }
    })
  const { of } = await place()
  expect(of, where).toBeGreaterThan(0)
  const reached: number[] = []
  for (let presses = 0; presses < of; presses++) {
    await page.keyboard.press('Tab')
    expect(await focused(page), where).toMatchObject({ isSeen: true })
    reached.push((await place()).at)
  }
  expect(reached, where).toEqual(Array.from({ length: of }, (_, at) => at))
}

/** Presses Tab until the element of this name has the focus. */
export async function tabTo(page: Page, name: string): Promise<void> {
  for (let presses = 0; presses < 40; presses++) {
    if ((await focused(page))?.name === name) return
    await page.keyboard.press('Tab')
  }
  throw new Error(`Tab never reaches ${name}`)
}
