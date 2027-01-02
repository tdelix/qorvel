import { batch, signal, type ReadonlySignal } from '@preact/signals'
import { isWide } from './wide.ts'

/** Every screen, by its address: the part after `#`, so that the server knows a single page. */
export const addresses = {
  home: '#/',
  pair: '#/pair',
  words: '#/pair/words',
  news: '#/news',
  list: '#/list',
  search: '#/search',
  manage: '#/manage',
  sources: '#/manage/sources',
  addSource: '#/manage/sources/add',
  /** Followed by which one, as the two next ones are. */
  editSource: '#/manage/sources/edit/',
  source: '#/manage/sources/',
  playlists: '#/manage/playlists',
  devices: '#/manage/devices',
  /** Followed by which one, as the one after it is. */
  remote: '#/manage/devices/remote/',
  copyDevice: '#/manage/devices/copy/',
  device: '#/manage/devices/',
  vault: '#/manage/vault',
  importBackup: '#/manage/vault/import',
  newCode: '#/manage/vault/code',
  profiles: '#/manage/profiles',
  /** Followed by which one. */
  profile: '#/manage/profiles/',
  settings: '#/manage/settings',
  profileSettings: '#/manage/settings/profile',
  hidden: '#/manage/hidden',
} as const
export type Screen = keyof typeof addresses

/** The four parts of the site, in the order of the bar. */
export const icons = ['home', 'list', 'search', 'manage'] as const
export type Icon = (typeof icons)[number]

/** Where the arrow at the top of a screen leads. The four parts have none. */
export const parents: Partial<Record<Screen, Screen>> = { pair: 'home', news: 'home', words: 'pair', sources: 'manage', addSource: 'sources', source: 'sources', editSource: 'source', playlists: 'manage', devices: 'manage', device: 'devices', remote: 'device', copyDevice: 'device', vault: 'manage', importBackup: 'vault', newCode: 'vault', profiles: 'manage', profile: 'profiles', settings: 'manage', hidden: 'manage', profileSettings: 'settings' }

export function iconOf(name: Screen): Icon {
  const parent = parents[name]
  return parent ? iconOf(parent) : (name as Icon)
}

/** What the list shows of itself: what the profile sees, what it hid, or both. */
export const filters = ['shown', 'hidden', 'all'] as const
export type Filter = (typeof filters)[number]

/** Kept in the history with a screen: the one that it was opened over, and what the list showed there. */
type Entry = { from?: Screen; filter?: Filter }
const entryHere = (): Entry => (history.state as Entry | null) ?? {}

/** Those of one thing, which their address ends with. In this order: an address that starts as another one does comes before it. */
const ofOne = ['editSource', 'source', 'remote', 'copyDevice', 'device', 'profile'] as const

/** What had a screen of its own, and is in the settings now. */
const inSettings = ['#/manage/settings/language', '#/manage/settings/colours']

function addressed(): Screen {
  const names = Object.keys(addresses) as Screen[]
  if (location.hash === addresses.hidden) {
    // It has no screen of its own: it is what the list shows of itself.
    history.replaceState({ ...entryHere(), filter: 'hidden' } satisfies Entry, '', addresses.list)
    return 'list'
  }
  if (inSettings.includes(location.hash)) {
    history.replaceState(history.state, '', addresses.settings)
    return 'settings'
  }
  return names.find((name) => addresses[name] === location.hash) ?? ofOne.find((name) => location.hash.startsWith(addresses[name])) ?? (location.hash.startsWith(ofGroup) ? 'list' : 'home')
}

/** Followed by which group of the list: each has its page. */
const ofGroup = `${addresses.list}/`
export const groupAddress = (group: string): string => ofGroup + encodeURI(group)
function addressedGroup(): string | null {
  if (!location.hash.startsWith(ofGroup)) return null
  try {
    return decodeURI(location.hash.slice(ofGroup.length)) || null
  } catch {
    // Not one that this site wrote.
    return null
  }
}

const current = signal<Screen>(addressed())
export const screen: ReadonlySignal<Screen> = current

const currentFilter = signal<Filter>(entryHere().filter ?? 'shown')
/** Whoever comes to the list by its icon starts from what shows. */
export const filterShown: ReadonlySignal<Filter> = currentFilter
export function showOnly(filter: Filter): void {
  history.replaceState({ ...entryHere(), filter } satisfies Entry, '')
  currentFilter.value = filter
}

const currentName = signal<string | null>(null)
/** What the device that is open is called, as the vault tells it, for the top of its page. */
export const deviceName: ReadonlySignal<string | null> = currentName
export const tellDevice = (name: string | null): void => void (currentName.value = name)

const currentGroup = signal(addressedGroup())
/** The group of the list that is open, as the address says it: it may be gone. Null for all of them. The one that was left for another screen stays until then. */
export const groupShown: ReadonlySignal<string | null> = currentGroup
const currentTitle = signal<string | null>(null)
/** What the group that is open is called, as the list tells it, for the top of its page. */
export const groupTitle: ReadonlySignal<string | null> = currentTitle
export const tellGroup = (title: string | null): void => void (currentTitle.value = title)

const ofDevice = ['remote', 'copyDevice', 'device'] as const
const addressedDevice = () => {
  const its = ofDevice.map((name) => addresses[name]).find((start) => location.hash.startsWith(start))
  return its ? location.hash.slice(its.length) : ''
}
const currentDevice = signal(addressedDevice())
/** The device that its screen is of, as the address says it: it may be none of the vault. */
export const deviceShown: ReadonlySignal<string> = currentDevice
export const deviceAddress = (id: string, name: (typeof ofDevice)[number] = 'device'): string => addresses[name] + id

const sourceNamed = (its: (typeof addresses)['source' | 'editSource'], id: string) => its + encodeURIComponent(id)
export const sourceAddress = (id: string): string => sourceNamed(addresses.source, id)
export const editSourceAddress = (id: string): string => sourceNamed(addresses.editSource, id)
function addressedSource(): string {
  const its = [addresses.editSource, addresses.source].find((start) => location.hash.startsWith(start))
  try {
    return its ? decodeURIComponent(location.hash.slice(its.length)) : ''
  } catch {
    // Not one that this site wrote.
    return ''
  }
}
const currentSource = signal(addressedSource())
/** The source that its screen is of, as the address says it: it may be none of the vault. */
export const sourceShown: ReadonlySignal<string> = currentSource
export const profileAddress = (id: string): string => addresses.profile + encodeURIComponent(id)
function addressedProfile(): string {
  try {
    return location.hash.startsWith(addresses.profile) ? decodeURIComponent(location.hash.slice(addresses.profile.length)) : ''
  } catch {
    // Not one that this site wrote.
    return ''
  }
}
const currentProfile = signal(addressedProfile())
/** The profile that its screen is of, as the address says it: it may be none of the vault. */
export const profileShown: ReadonlySignal<string> = currentProfile
/** Where a link to `name` leads, from the screen that is shown. */
export const addressOf = (name: Screen): string => (name === 'source' ? sourceAddress(currentSource.value) : name === 'device' ? deviceAddress(currentDevice.value) : addresses[name])

// Fired by a link to another `#` address as well as by the Back button of the browser.
addEventListener('popstate', () => {
  // By a link, where the page was: that is where the arrow leads.
  if (location.hash === addresses.hidden && !history.state) history.replaceState({ from: current.value } satisfies Entry, '')
  sought = null
  show()
  currentDevice.value = addressedDevice()
  if (current.value === 'profile') currentProfile.value = addressedProfile()
  if (current.value === 'source' || current.value === 'editSource') currentSource.value = addressedSource()
})

function show(): void {
  batch(() => {
    current.value = addressed()
    if (current.value !== 'list') return endFilling()
    currentGroup.value = addressedGroup()
    currentFilter.value = entryHere().filter ?? 'shown'
  })
}

/** From the list itself, which the arrow then leads back to. With the groups beside it, one takes the place of the other: going back does not go through all of those that were looked at. */
export function openGroup(group: string): void {
  if (isWide.value && currentGroup.value !== null) history.replaceState({ ...entryHere(), filter: currentFilter.value } satisfies Entry, '', groupAddress(group))
  else history.pushState({ from: 'list', filter: currentFilter.value } satisfies Entry, '', groupAddress(group))
  show()
}

/** Back to all the groups, in the place of the one that is open. */
export function leaveGroup(): void {
  if (currentGroup.value === null) return
  history.replaceState({ filter: currentFilter.value } satisfies Entry, '', addresses.list)
  show()
}

export function openSearch(): void {
  if (current.value === 'search') return
  sought = null
  history.pushState({ from: current.value } satisfies Entry, '', addresses.search)
  current.value = 'search'
}

export function closeSearch(): void {
  if (current.value !== 'search') return
  const { from } = entryHere()
  if (from) history.back()
  else history.replaceState(null, '', addresses.home)
  // At once: going back takes a moment, and a second tap must not go back twice.
  current.value = from ?? 'home'
}

/** What a screen that the search opens is to show: a group, or a channel of it; or a setting. */
export type Sought = { group: string; channel: string | null } | { setting: string }
let sought: Sought | null = null
/** What the screen that is open is to show, as long as it did not. */
export const soughtHere = (): Sought | null => sought
export const tellShown = (): void => void (sought = null)

/** Opens the place that was found, from where the arrow and the search lead back to what was typed. */
export function openFound(name: Screen, its: Sought | null): void {
  history.pushState({ from: 'search' } satisfies Entry, '', name === 'list' && its && 'group' in its ? groupAddress(its.group) : addresses[name])
  sought = its
  show()
}
export const isOpenedFromSearch = (): boolean => entryHere().from === 'search'

/** What was hidden, from the menus of the list, which the arrow then leads back to. */
export function openHidden(): void {
  history.pushState({ from: current.value } satisfies Entry, '', addresses.hidden)
  show()
}

const filled = signal<string | null>(null)
/** The playlist that what is ticked in the list is to go into, as long as the list is open for that. */
export const playlistToFill: ReadonlySignal<string | null> = filled
export const endFilling = (): void => void (filled.value = null)
/** The list, for `playlist` to be filled from it: the arrow then leads back there. */
export function openToFill(playlist: string): void {
  history.pushState({ from: current.value } satisfies Entry, '', addresses.list)
  show()
  filled.value = playlist
}

export function backToPlaylists(): void {
  if (entryHere().from === 'playlists') return history.back()
  history.pushState(null, '', addresses.playlists)
  show()
}

/** Where the arrow of `name`, the screen that is shown, leads: `isBack` when that is one step back in the history. */
export function wayOut(name: Screen): { to: Screen; isBack: boolean } | null {
  // The search has its cross.
  const from = name === 'search' ? undefined : entryHere().from
  const isGroup = name === 'list' && currentGroup.value !== null
  // The groups are beside it.
  if (isGroup && isWide.value && from === 'list') return null
  const to = from ?? (isGroup && !isWide.value ? 'list' : parents[name])
  return to ? { to, isBack: from !== undefined } : null
}
