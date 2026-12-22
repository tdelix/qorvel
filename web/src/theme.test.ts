// @vitest-environment happy-dom
import { beforeEach, expect, test, vi } from 'vitest'

beforeEach(() => {
  localStorage.clear()
  vi.resetModules()
})

test('the site is dark until light is chosen, and remembers the choice', async () => {
  const first = await import('./theme.ts')
  expect(first.theme.value).toBe('dark')
  first.chooseTheme('light')
  expect(document.documentElement.dataset['theme']).toBe('light')

  vi.resetModules()
  const next = await import('./theme.ts')
  expect(next.theme.value).toBe('light')
})

test('an unknown saved theme is ignored', async () => {
  localStorage.setItem('qorvel.theme', 'purple')
  const { theme } = await import('./theme.ts')
  expect(theme.value).toBe('dark')
})
