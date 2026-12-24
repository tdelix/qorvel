// @vitest-environment happy-dom
import { expect, test, vi } from 'vitest'

const open = async (hash: string) => {
  vi.resetModules()
  history.replaceState(null, '', hash)
  return import('./navigation.ts')
}

test('the address decides the screen, home when it names none', async () => {
  expect((await open('#/manage/settings')).screen.value).toBe('settings')
  expect((await open('#/nowhere')).screen.value).toBe('home')
  expect((await open('#')).screen.value).toBe('home')
})

test('a screen under another belongs to the same icon', async () => {
  const { iconOf } = await open('#/')
  expect(iconOf('language')).toBe('manage')
  expect(iconOf('list')).toBe('list')
})

test('closing the search returns to the screen it was opened from, even after a reload', async () => {
  const first = await open('#/list')
  first.openSearch()
  // A reload reads the address again and keeps the entry of the history.
  vi.resetModules()
  const { closeSearch, screen } = await import('./navigation.ts')
  expect(screen.value).toBe('search')
  const back = vi.spyOn(history, 'back').mockImplementation(() => {})
  closeSearch()
  closeSearch()
  expect(screen.value).toBe('list')
  expect(back).toHaveBeenCalledTimes(1)
})

test('closing the search goes home when it was the first screen opened', async () => {
  const { closeSearch, screen } = await open('#/search')
  closeSearch()
  expect(screen.value).toBe('home')
  expect(location.hash).toBe('#/')
})

test('the hidden items lead back to the screen they were opened from, even after a reload, and under Manage otherwise', async () => {
  const first = await open('#/list')
  first.openHidden()
  expect(location.hash).toBe('#/manage/hidden')
  vi.resetModules()
  const { screen, wayOut } = await import('./navigation.ts')
  expect(wayOut(screen.value)).toEqual({ to: 'list', isBack: true })
  const { wayOut: another } = await open('#/manage/hidden')
  expect(another('hidden')).toEqual({ to: 'manage', isBack: false })
  expect(another('list')).toBeNull()
})
