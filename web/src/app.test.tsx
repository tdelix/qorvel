// @vitest-environment happy-dom
import { render } from 'preact'
import { expect, test, vi } from 'vitest'
import { App } from './app.tsx'
import { chooseLanguage } from './language.ts'

test('a view follows the language without being drawn again by hand', async () => {
  await chooseLanguage('en')
  render(<App />, document.body)
  expect(document.querySelector('h1')?.textContent).toBe('Home')

  await chooseLanguage('nl')
  await vi.waitFor(() => expect(document.querySelector('h1')?.textContent).toBe('Start'))
})
