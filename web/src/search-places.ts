import { themeName } from './colours.tsx'
import { ownTitles } from './devices/own-titles.ts'
import { language, languageNames, plural, text } from './language.ts'
import { countryTitle, themeTitle, titleOf } from './list/names.ts'
import type { EffectiveList, Ranking } from './list/effective-list.ts'
import { addresses, openFound, type Screen, type Sought } from './navigation.ts'
import { titles } from './screen-titles.ts'
import { headings } from './settings/controls.tsx'
import { ofProfile } from './settings/registry.ts'
import { Findable, type Query, type ShownGroup } from './shared/shared.mjs'
import { theme } from './theme.ts'

/** What the search leads to, by what it is, in the order it is told. */
export const kinds = ['country', 'theme', 'group', 'playlist', 'setting', 'channel'] as const
export type Kind = (typeof kinds)[number]

/** A line of the search: a place of the site, and what opens it there. */
export type Place = { id: string; title: string; about: string; to: string; open(): void }

/** What may be found: there may be thousands of them, of which few are drawn. */
export type ToFind<Its> = { name: Findable; item: () => Its }

const toFind = (id: string, title: string, about: () => string, screen: Screen, sought: () => Sought | null): ToFind<Place> => ({
  name: new Findable(title),
  item: () => ({ id, title, about: about(), to: addresses[screen], open: () => openFound(screen, sought()) }),
})

const isOwn = ({ grouping }: ShownGroup) => (grouping ?? null) === null
type Groups = Pick<EffectiveList, 'groupsBy'>

/** Every channel once, whatever the groups it is in. */
export function* channelsToFind({ groupsBy }: Groups, ranking: Ranking): Generator<ToFind<Place>> {
  const met = new Set<string>()
  const groups = groupsBy(ranking)
  for (const group of groups) {
    for (const { id, name, country = null, theme = null } of group.channels) {
      if (met.has(id)) continue
      met.add(id)
      const about = () => [country && countryTitle(country), theme && themeTitle(theme)].filter(Boolean).join(' · ')
      yield toFind(id, name, about, 'list', () => ({ group: groupOf(groups, id), channel: id }))
    }
  }
}

/** Where it is in the list as it is ranked: under its heading rather than among the groups of the user, which come first. */
function groupOf(groups: ShownGroup[], channel: string): string {
  const holding = groups.filter(({ channels }) => channels.some(({ id }) => id === channel))
  return (holding.find((group) => !isOwn(group)) ?? holding[0])!.id
}

/** The countries and the themes whatever the ranking, the groups of the user, and those of a country and a theme when the list is ranked so. */
export function groupsToFind({ groupsBy }: Groups, ranking: Ranking): Record<'country' | 'theme' | 'group', ToFind<Place>[]> {
  const of = (groups: ShownGroup[]) =>
    groups.map((group) => toFind(group.id, titleOf(group), () => plural('list_group_channels', group.channels.length), 'list', () => ({ group: group.id, channel: null })))
  const ranked = (its: Ranking) => of(groupsBy(its).filter((group) => !isOwn(group)))
  return {
    country: ranked('country'),
    theme: ranked('theme'),
    group: [...of(groupsBy(ranking).filter(isOwn)), ...(ranking === 'country_theme' ? ranked(ranking) : [])],
  }
}

export const playlistsToFind = ({ playlists }: Pick<EffectiveList, 'playlists'>): ToFind<Place>[] =>
  playlists.map(({ id, name, channels }) => toFind(id, name, () => plural('list_group_channels', channels.length), 'playlists', () => ({ group: id, channel: null })))

/** What holds for the whole household, or shows again what was hidden: an app asks a child for the PIN first. */
const ofAdults = ['sources', 'addSource', 'devices', 'profiles', 'vault', 'importBackup', 'newCode', 'hidden'] as const satisfies Screen[]

/** The settings of the profile, then the pages of the site under Manage. In a browser that is of no vault, those of the browser alone. */
export function settingsToFind(profile: { isChild: boolean } | null): ToFind<Place>[] {
  const page = (screen: Screen, about = () => text('nav_manage')) => toFind(screen, text(titles[screen]), about, screen, () => null)
  const ofBrowser = [
    toFind('language', text('site_language'), () => languageNames[language.value], 'settings', () => ({ setting: 'language' })),
    toFind('colours', text('site_theme'), () => themeName(theme.value), 'settings', () => ({ setting: 'colours' })),
  ]
  if (!profile) return ofBrowser
  const ownSettings = [...ofProfile].flatMap(([heading, keys]) =>
    keys.map((key) => toFind(key, text(ownTitles[key]!), () => text(headings[heading]!), 'profileSettings', () => ({ setting: key }))),
  )
  const pages: Screen[] = ['playlists', ...(profile.isChild ? [] : ofAdults)]
  return [...ownSettings, ...ofBrowser, ...pages.map((screen) => page(screen))]
}

/** Takes what `query` finds, as in the app: what has a name that begins with its first word comes first. */
export class Finder<Its> {
  readonly #first: ToFind<Its>[] = []
  readonly #others: ToFind<Its>[] = []
  readonly #query: Query

  constructor(query: Query) {
    this.#query = query
  }

  look(its: ToFind<Its>): void {
    const isFirst = this.#query.isFirst(its.name) ?? null
    if (isFirst !== null) (isFirst ? this.#first : this.#others).push(its)
  }

  found(): ToFind<Its>[] {
    return [...this.#first, ...this.#others]
  }
}
