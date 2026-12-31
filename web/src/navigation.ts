import { signal, type ReadonlySignal } from '@preact/signals'

/** Every screen, by its address: the part after `#`, so that the server knows a single page. */
export const addresses = {
  home: '#/',
  pair: '#/pair',
  words: '#/pair/words',
  list: '#/list',
  search: '#/search',
  manage: '#/manage',
  sources: '#/manage/sources',
  addSource: '#/manage/sources/add',
  playlists: '#/manage/playlists',
  devices: '#/manage/devices',
  /** Followed by which one. */
  device: '#/manage/devices/',
  vault: '#/manage/vault',
  importBackup: '#/manage/vault/import',
  newCode: '#/manage/vault/code',
  settings: '#/manage/settings',
  profileSettings: '#/manage/settings/profile',
  hidden: '#/manage/hidden',
  language: '#/manage/settings/language',
  colours: '#/manage/settings/colours',
} as const
export type Screen = keyof typeof addresses

/** The four parts of the site, in the order of the bar. */
export const icons = ['home', 'list', 'search', 'manage'] as const
export type Icon = (typeof icons)[number]

/** Where the arrow at the top of a screen leads. The four parts have none. */
export const parents: Partial<Record<Screen, Screen>> = { pair: 'home', words: 'pair', sources: 'manage', addSource: 'sources', playlists: 'manage', devices: 'manage', device: 'devices', vault: 'manage', importBackup: 'vault', newCode: 'vault', settings: 'manage', hidden: 'manage', profileSettings: 'settings', language: 'settings', colours: 'settings' }

export function iconOf(name: Screen): Icon {
  const parent = parents[name]
  return parent ? iconOf(parent) : (name as Icon)
}

function addressed(): Screen {
  const names = Object.keys(addresses) as Screen[]
  return names.find((name) => addresses[name] === location.hash) ?? (location.hash.startsWith(addresses.device) ? 'device' : 'home')
}

const current = signal<Screen>(addressed())
export const screen: ReadonlySignal<Screen> = current

const addressedDevice = () => (location.hash.startsWith(addresses.device) ? location.hash.slice(addresses.device.length) : '')
const currentDevice = signal(addressedDevice())
/** The device that its screen is of, as the address says it: it may be none of the vault. */
export const deviceShown: ReadonlySignal<string> = currentDevice

// Fired by a link to another `#` address as well as by the Back button of the browser.
addEventListener('popstate', () => {
  current.value = addressed()
  currentDevice.value = addressedDevice()
})

/** Kept in the history with a screen that was opened over another one: that one. */
type Entry = { from: Screen }

export function openSearch(): void {
  if (current.value === 'search') return
  history.pushState({ from: current.value } satisfies Entry, '', addresses.search)
  current.value = 'search'
}

export function closeSearch(): void {
  if (current.value !== 'search') return
  const entry = history.state as Entry | null
  if (entry) history.back()
  else history.replaceState(null, '', addresses.home)
  // At once: going back takes a moment, and a second tap must not go back twice.
  current.value = entry?.from ?? 'home'
}

/** From the menus of the list, which the arrow of that screen then leads back to. */
export function openHidden(): void {
  history.pushState({ from: current.value } satisfies Entry, '', addresses.hidden)
  current.value = 'hidden'
}

/** Where the arrow of `name`, the screen that is shown, leads: `isBack` when that is one step back in the history. */
export function wayOut(name: Screen): { to: Screen; isBack: boolean } | null {
  const from = name === 'hidden' ? (history.state as Entry | null)?.from : undefined
  const to = from ?? parents[name]
  return to ? { to, isBack: from !== undefined } : null
}
