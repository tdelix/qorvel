import { expect, type Page } from '@playwright/test'
import { expectAccessible, expectToFit, test } from './checks.ts'

const tooOld = 'Ce navigateur est trop ancien pour QorveL.'

async function expectRefusal(page: Page, words: string) {
  await expect(page.getByRole('heading', { level: 1 })).toHaveText('QorveL')
  await expect(page.getByRole('main')).toContainText(words)
  await expect(page.getByRole('navigation')).toHaveCount(0)
}

test.describe('in French', () => {
  test.use({ locale: 'fr-BE' })

  for (const missing of ['X25519', 'Ed25519']) {
    test(`a browser without ${missing} gets a message instead of the site`, async ({ page }) => {
      await page.addInitScript((name) => {
        const generateKey = SubtleCrypto.prototype.generateKey as (...values: unknown[]) => Promise<unknown>
        Object.assign(SubtleCrypto.prototype, {
          generateKey(this: SubtleCrypto, algorithm: { name: string }, ...others: unknown[]) {
            if (algorithm.name === name) return Promise.reject(new DOMException('Unrecognized name.', 'NotSupportedError'))
            return generateKey.call(this, algorithm, ...others)
          },
        })
      }, missing)
      await page.goto('/')
      await expectRefusal(page, tooOld)
    })
  }

  test('a browser without locks between its tabs gets the same message', async ({ page }) => {
    await page.addInitScript(() => Reflect.deleteProperty(Navigator.prototype, 'locks'))
    await page.goto('/')
    await expectRefusal(page, tooOld)
  })

  test('a browser without WebCrypto gets the same message', async ({ page }) => {
    await page.addInitScript(() => Object.defineProperty(Crypto.prototype, 'subtle', { value: undefined }))
    await page.goto('/')
    await expectRefusal(page, tooOld)
    await page.evaluate(() => document.fonts.ready)
    await expect(page).toHaveScreenshot('refusal-browser.png')
    await expectAccessible(page, 'refusal')
    await expectToFit(page, 'refusal')
  })
})

const insecure = {
  'en-GB': 'QorveL only opens over HTTPS',
  'fr-BE': 'QorveL ne s’ouvre qu’en HTTPS',
  'nl-BE': 'QorveL werkt alleen via HTTPS',
  'de-DE': 'QorveL funktioniert nur über HTTPS',
  'es-ES': 'QorveL solo se abre por HTTPS',
}

for (const [locale, words] of Object.entries(insecure)) {
  test.describe(locale, () => {
    test.use({ locale })

    test('an http address of the network is refused, and the message says why', async ({ page, baseURL }) => {
      // The browser believes it is at this address; the preview answers.
      await page.route('http://qorvel.test/**', async (route) => {
        const { pathname } = new URL(route.request().url())
        await route.fulfill({ response: await route.fetch({ url: baseURL + pathname }) })
      })
      await page.goto('http://qorvel.test/')
      expect(await page.evaluate(() => isSecureContext)).toBe(false)
      await expectRefusal(page, words)
      await page.evaluate(() => document.fonts.ready)
      await expectToFit(page, locale)
    })
  })
}
