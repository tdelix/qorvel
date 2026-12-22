import { expect, test } from '@playwright/test'
import { serverHeaders } from '../server-headers.ts'

test('the built site opens under its security policy, from its own address only', async ({ page, baseURL }) => {
  const problems: string[] = []
  const elsewhere: string[] = []
  page.on('console', (message) => {
    if (message.type() === 'error' || message.type() === 'warning') problems.push(message.text())
  })
  page.on('pageerror', (error) => problems.push(error.message))
  page.on('request', (request) => {
    if (new URL(request.url()).origin !== baseURL) elsewhere.push(request.url())
  })

  const response = await page.goto('/')
  expect(response?.headers()['content-security-policy']).toBe(serverHeaders['Content-Security-Policy'])
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()

  expect(problems).toEqual([])
  expect(elsewhere).toEqual([])
})

test('the built page holds no inline script, style or event handler', async ({ page, request }) => {
  const html = await (await request.get('/')).text()
  // Parsed without running anything, so that only what the build wrote is looked at.
  const found = await page.evaluate((source) => {
    const elements = [...new DOMParser().parseFromString(source, 'text/html').querySelectorAll('*')]
    const isInline = (element: Element) =>
      (element.localName === 'script' && !element.hasAttribute('src')) ||
      element.localName === 'style' ||
      element.getAttributeNames().some((name) => name === 'style' || name.startsWith('on'))
    return {
      scripts: elements.filter((element) => element.localName === 'script').length,
      inline: elements.filter(isInline).map((element) => element.outerHTML),
    }
  }, html)

  expect(found.scripts).toBeGreaterThan(0)
  expect(found.inline).toEqual([])
})
