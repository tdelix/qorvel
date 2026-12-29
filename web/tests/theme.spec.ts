import AxeBuilder from '@axe-core/playwright'
import { expect } from '@playwright/test'
import { test } from './checks.ts'

const tokens = ['bg', 'sf', 'sf2', 'ln', 'ln2', 'ac', 'tx', 'tx2', 'on-ac', 'danger']

for (const theme of ['dark', 'light']) {
  test.describe(theme, () => {
    test.beforeEach(async ({ page }) => {
      await page.addInitScript((name) => localStorage.setItem('qorvel.theme', name), theme)
      await page.goto('/')
      await expect(page.locator('html')).toHaveAttribute('data-theme', theme)
      // One swatch per token, then the texts in the colours and weights the screens combine.
      await page.evaluate((names) => {
        const sheet = document.createElement('main')
        const line = (text: string, colour: string, background: string, weight: number) => {
          const p = document.createElement('p')
          p.textContent = text
          Object.assign(p.style, { color: `var(--${colour})`, background: `var(--${background})`, fontWeight: `${weight}`, margin: '0', padding: '4px 14px' })
          sheet.append(p)
        }
        for (const name of names) {
          const swatch = document.createElement('div')
          Object.assign(swatch.style, { background: `var(--${name})`, height: '28px' })
          sheet.append(swatch)
        }
        for (const background of ['bg', 'sf', 'sf2']) {
          line('Text 400: 0123456789 ÀÉÎÕÜ ßœñ', 'tx', background, 400)
          line('Secondary 400: 0123456789', 'tx2', background, 400)
          line('Accent 700: 0123456789', 'ac', background, 700)
          line('Title 800: QorveL', 'tx', background, 800)
          line('Danger 700', 'danger', background, 700)
        }
        line('On the accent 700', 'on-ac', 'ac', 700)
        document.body.replaceChildren(sheet)
      }, tokens)
    })

    test('the tokens look as validated', async ({ page }) => {
      await page.evaluate(() => document.fonts.ready)
      await expect(page).toHaveScreenshot(`tokens-${theme}.png`)
    })

    test('every text stands out by 4.5 to 1 at least', async ({ page }) => {
      const { violations, passes } = await new AxeBuilder({ page }).withRules(['color-contrast']).analyze()
      expect(violations.flatMap((violation) => violation.nodes.map((node) => node.failureSummary))).toEqual([])
      expect(passes.flatMap((pass) => pass.nodes)).toHaveLength(16)
    })
  })
}

test('the three weights of the font come from the site', async ({ page, baseURL }) => {
  const fonts: string[] = []
  page.on('response', (response) => {
    if (response.request().resourceType() === 'font') fonts.push(response.url())
  })
  await page.goto('/')
  const loaded = await page.evaluate(async () => {
    const found = await Promise.all([400, 700, 800].map((weight) => document.fonts.load(`${weight} 16px Archivo`)))
    return found.map((faces) => faces.map((face) => `${face.weight} ${face.status}`))
  })
  expect(loaded).toEqual([['400 loaded'], ['700 loaded'], ['800 loaded']])
  expect(fonts).toHaveLength(3)
  for (const font of fonts) expect(font).toMatch(new RegExp(`^${baseURL}/assets/.*\\.woff2$`))
  expect((await page.request.get('/licences/archivo-ofl.txt')).ok()).toBe(true)
})
