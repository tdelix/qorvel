import adultWords from '../../../core/dictionaries/adult.json'
import { number, text } from '../language.ts'
import { countryTitle, themeTitle } from '../list/channel-list.tsx'
import type { ReadSources } from '../list/effective-list.ts'
import { AdultWords, type HiddenLine, type Overlay } from '../shared/shared.mjs'
import type { ItemToShow } from './items-to-show.tsx'

const adults = new AdultWords(adultWords.words, adultWords.stems, adultWords.exceptions)

/** What `profile` hid, without what is adult. */
export const hiddenLines = (overlay: Overlay, profile: string, read: Pick<ReadSources, 'delivered'>): HiddenLine[] => overlay.hidden(profile, read.delivered, adults)

/** As the TV names it; null for what nobody knows the name of. */
export function nameOf({ kind, name = null, country = null, theme = null }: HiddenLine): string | null {
  if (kind === 'country') return countryTitle(country)
  if (kind === 'theme') return themeTitle(theme)
  if (kind === 'country_theme') return `${countryTitle(country)} · ${themeTitle(theme)}`
  return name || null
}

/** The same, one without a name saying so, never by its identifier. */
export const titleOf = (line: HiddenLine): string => nameOf(line) ?? text(line.kind === 'channel' ? 'playlist_missing_unnamed' : 'site_hidden_unnamed')

const kinds: Record<string, 'hidden_items_channel' | 'hidden_items_group' | 'hidden_items_country' | 'hidden_items_theme' | 'rail_movies' | 'rail_series'> = {
  channel: 'hidden_items_channel',
  group: 'hidden_items_group',
  country_theme: 'hidden_items_group',
  country: 'hidden_items_country',
  theme: 'hidden_items_theme',
  movies: 'rail_movies',
  series: 'rail_series',
}
export const kindOf = ({ kind }: HiddenLine): string => text(kinds[kind]!)

function aboutOf(line: HiddenLine): string {
  const its = kindOf(line)
  if (line.gone) return `${its} · ${text('playlist_missing')}`
  return line.qualities > 1 ? text('channel_quality_and_count', its, number(line.qualities)) : its
}

export function itemOf(line: HiddenLine): ItemToShow {
  const title = titleOf(line)
  return { id: line.id, title, about: aboutOf(line), action: text('hidden_items_show_action'), shows: [line.id], asked: title }
}
