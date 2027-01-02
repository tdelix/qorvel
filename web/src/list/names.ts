import { language, text } from '../language.ts'
import type { ShownGroup } from '../shared/shared.mjs'
import type { TextValues } from '../texts/index.ts'

/** What stands for the logo, which the index does not have: the first letters of two words. */
export const initials = (name: string): string =>
  (name.match(/[\p{L}\p{N}]+/gu) ?? [])
    .slice(0, 2)
    .map((word) => [...word][0])
    .join('')
    .toUpperCase()

const themes: Record<string, keyof TextValues> = {
  sport: 'theme_sport',
  news: 'theme_news',
  kids: 'theme_kids',
  movies: 'theme_movies',
  music: 'theme_music',
  documentary: 'theme_documentary',
  general: 'theme_general',
  entertainment: 'theme_entertainment',
  series: 'theme_series',
  religion: 'theme_religion',
  radio: 'theme_radio',
  regional: 'theme_regional',
  vod_entertainment: 'theme_vod_entertainment',
  vod_kids: 'theme_vod_kids',
  pluto_tv: 'theme_pluto_tv',
  samsung_tv_plus: 'theme_samsung_tv_plus',
  rakuten_tv: 'theme_rakuten_tv',
  tf1_plus: 'theme_tf1_plus',
  molotov: 'theme_molotov',
  m6_plus: 'theme_m6_plus',
}
export const themeTitle = (code: string | null): string => text(code !== null && Object.hasOwn(themes, code) ? (themes[code] as 'theme_other') : 'theme_other')

/** Two letters: anything else is a region (`LATAM`), which no language names. */
export const countryTitle = (code: string | null): string =>
  code === null ? text('list_country_unknown') : /^[A-Z]{2}$/.test(code) ? (new Intl.DisplayNames(language.value, { type: 'region', fallback: 'code' }).of(code) ?? code) : code

/** As the TV names it: by what the user or the provider called it, or by what it holds. */
export function titleOf({ grouping, id, name, channels }: ShownGroup): string {
  if (name) return name
  const { country = null, theme = null } = channels[0] ?? {}
  if (grouping === 'country') return countryTitle(country)
  if (grouping === 'theme') return themeTitle(theme)
  if (grouping === 'country_theme') return `${countryTitle(country)} · ${themeTitle(theme)}`
  return id === 'favorites' ? text('list_favourites') : id
}
