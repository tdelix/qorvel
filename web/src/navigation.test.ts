// @vitest-environment happy-dom
import { expect, test, vi } from 'vitest'

const open = async (hash: string, isWide = false) => {
  vi.resetModules()
  history.replaceState(null, '', hash)
  // A phone has no room for the groups beside a page.
  vi.spyOn(window, 'matchMedia').mockReturnValue({ matches: isWide, addEventListener: () => {} } as never)
  return import('./navigation.ts')
}

test('the address decides the screen, home when it names none', async () => {
  expect((await open('#/manage/settings')).screen.value).toBe('settings')
  expect((await open('#/nowhere')).screen.value).toBe('home')
  expect((await open('#')).screen.value).toBe('home')
})

test('a screen under another belongs to the same icon', async () => {
  const { iconOf } = await open('#/')
  expect(iconOf('importBackup')).toBe('manage')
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

test('what was hidden is shown by the list, from the menus and at its former address, even after a reload', async () => {
  const first = await open('#/list/country/BE')
  first.openHidden()
  const isThere = { hash: '#/list', screen: 'list', group: null, filter: 'hidden' }
  const at = ({ screen, groupShown, filterShown }: typeof first) => ({ hash: location.hash, screen: screen.value, group: groupShown.value, filter: filterShown.value })
  expect(at(first)).toEqual(isThere)
  expect(first.wayOut('list')).toEqual({ to: 'list', isBack: true })
  vi.resetModules()
  const again = await import('./navigation.ts')
  expect(at(again)).toEqual(isThere)
  // Its groups are looked at in the same way, until the list is opened anew.
  again.openGroup('country/FR')
  expect(at(again)).toEqual({ ...isThere, hash: '#/list/country/FR', group: 'country/FR' })
  again.showOnly('all')
  expect(at(again).filter).toBe('all')
  history.replaceState(null, '', '#/list')
  dispatchEvent(new PopStateEvent('popstate'))
  expect(at(again).filter).toBe('shown')

  // From a link that somebody kept.
  const kept = await open('#/manage/hidden')
  expect(at(kept)).toEqual(isThere)
  expect(kept.wayOut('list')).toBeNull()
})

test('the language and the colours of the site are in the settings, at their former addresses too', async () => {
  for (const name of ['language', 'colours']) {
    const { screen, wayOut } = await open(`#/manage/settings/${name}`)
    expect([location.hash, screen.value]).toEqual(['#/manage/settings', 'settings'])
    expect(wayOut('settings')).toEqual({ to: 'manage', isBack: false })
  }
})

test('a place that was found leads back to the search, and tells once what it is opened for', async () => {
  const { openFound, soughtHere, tellShown, wayOut, isOpenedFromSearch, screen } = await open('#/search')
  expect(isOpenedFromSearch()).toBe(false)
  openFound('list', { group: 'country/BE', channel: null })
  expect(location.hash).toBe('#/list/country/BE')
  expect(isOpenedFromSearch()).toBe(true)
  expect(wayOut(screen.value)).toEqual({ to: 'search', isBack: true })
  expect(soughtHere()).toEqual({ group: 'country/BE', channel: null })
  tellShown()
  expect(soughtHere()).toBeNull()
  openFound('list', { group: 'country/BE', channel: null })
  dispatchEvent(new PopStateEvent('popstate'))
  expect(soughtHere()).toBeNull()
})

test('each group of the list has its address, which leads back to all of them', async () => {
  const { groupAddress, groupShown, openGroup, screen, wayOut, leaveGroup } = await open('#/list')
  expect([screen.value, groupShown.value, wayOut('list')]).toEqual(['list', null, null])
  openGroup('country/BE')
  expect([location.hash, screen.value, groupShown.value]).toEqual(['#/list/country/BE', 'list', 'country/BE'])
  expect(wayOut('list')).toEqual({ to: 'list', isBack: true })
  leaveGroup()
  expect([location.hash, groupShown.value]).toEqual(['#/list', null])

  // Whatever is in it, and when the page opens there.
  for (const group of ['country/', 'personal_group/me/ab c%é#?', 'country_theme/BE/sport']) {
    const first = await open(groupAddress(group))
    expect([first.screen.value, first.groupShown.value], group).toEqual(['list', group])
    expect(first.wayOut('list')).toEqual({ to: 'list', isBack: false })
  }
  expect((await open('#/list/%')).groupShown.value).toBeNull()
})

test('with the groups beside it, one takes the place of the other in the history', async () => {
  const { groupShown, openGroup } = await open('#/list', true)
  const before = history.length
  for (const group of ['country/BE', 'country/FR', 'country/NL']) openGroup(group)
  expect([history.length - before, location.hash, groupShown.value]).toEqual([1, '#/list/country/NL', 'country/NL'])
  // What was opened from the search still leads back there.
  const found = await open('#/', true)
  found.openFound('list', { group: 'country/BE', channel: null })
  found.openGroup('country/FR')
  expect(found.wayOut('list')).toEqual({ to: 'search', isBack: true })
})

test('the search that is opened from a group leads back to it', async () => {
  const { closeSearch, groupShown, openSearch, screen } = await open('#/list/country/BE')
  openSearch()
  expect(groupShown.value).toBe('country/BE')
  vi.spyOn(history, 'back').mockImplementation(() => {})
  closeSearch()
  expect([screen.value, groupShown.value]).toEqual(['list', 'country/BE'])
})

test('a source and what changes it have an address of their own, whatever its identifier is made of', async () => {
  const id = 'a/b%c é'
  const { sourceAddress, editSourceAddress } = await open('#/')
  const at = async (hash: string) => {
    const { screen, sourceShown, wayOut, addressOf } = await open(hash)
    const out = wayOut(screen.value)!
    return { screen: screen.value, source: sourceShown.value, out: addressOf(out.to) }
  }
  expect(await at(sourceAddress(id))).toEqual({ screen: 'source', source: id, out: '#/manage/sources' })
  expect(await at(editSourceAddress(id))).toEqual({ screen: 'editSource', source: id, out: sourceAddress(id) })
  expect((await at('#/manage/sources/add')).screen).toBe('addSource')
  expect(await at('#/manage/sources/%')).toMatchObject({ screen: 'source', source: '' })
})
