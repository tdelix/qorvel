import { signal, type ReadonlySignal } from '@preact/signals'

/** Every screen, by its address: the part after `#`, so that the server knows a single page. */
export const addresses = {
  home: '#/',
  pair: '#/pair',
  list: '#/list',
  search: '#/search',
  manage: '#/manage',
  sources: '#/manage/sources',
  addSource: '#/manage/sources/add',
  settings: '#/manage/settings',
  language: '#/manage/settings/language',
  colours: '#/manage/settings/colours',
} as const
export type Screen = keyof typeof addresses

/** The four parts of the site, in the order of the bar. */
export const icons = ['home', 'list', 'search', 'manage'] as const
export type Icon = (typeof icons)[number]

/** Where the arrow at the top of a screen leads. The four parts have none. */
export const parents: Partial<Record<Screen, Screen>> = { pair: 'home', sources: 'manage', addSource: 'sources', settings: 'manage', language: 'settings', colours: 'settings' }

export function iconOf(name: Screen): Icon {
  const parent = parents[name]
  return parent ? iconOf(parent) : (name as Icon)
}

function addressed(): Screen {
  const names = Object.keys(addresses) as Screen[]
  return names.find((name) => addresses[name] === location.hash) ?? 'home'
}

const current = signal<Screen>(addressed())
export const screen: ReadonlySignal<Screen> = current

// Fired by a link to another `#` address as well as by the Back button of the browser.
addEventListener('popstate', () => {
  current.value = addressed()
})

/** Kept with the entry of the search in the history: the screen just before it. */
type SearchEntry = { from: Screen }

export function openSearch(): void {
  if (current.value === 'search') return
  history.pushState({ from: current.value } satisfies SearchEntry, '', addresses.search)
  current.value = 'search'
}

export function closeSearch(): void {
  if (current.value !== 'search') return
  const entry = history.state as SearchEntry | null
  if (entry) history.back()
  else history.replaceState(null, '', addresses.home)
  // At once: going back takes a moment, and a second tap must not go back twice.
  current.value = entry?.from ?? 'home'
}
