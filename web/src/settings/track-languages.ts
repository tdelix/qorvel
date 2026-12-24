import { interfaceLanguages, otherTrackLanguages } from '../shared/shared.mjs'

export const baseOf = (tag: string) => tag.split('-')[0]!

/** The name of the language `tag` for who reads `reader`, as a title. */
export function trackLanguageName(tag: string, reader: string): string {
  let name = tag
  try {
    name = new Intl.DisplayNames([reader], { type: 'language' }).of(baseOf(tag)) ?? tag
  } catch {
    // Another version wrote something that is no language: it is shown as it is.
  }
  return name.charAt(0).toLocaleUpperCase(reader) + name.slice(1)
}

/** Those to choose from, as `reader` looks for them: the languages of the app, then the others, each by name; `chosen` is always one of them. */
export function offeredTrackLanguages(chosen: string | null, reader: string): string[] {
  const byName = (tags: string[]) => tags.sort((one, other) => trackLanguageName(one, reader).localeCompare(trackLanguageName(other, reader), reader))
  const spoken = interfaceLanguages.get().map(baseOf)
  const others = new Set([...otherTrackLanguages.get(), ...(chosen ? [chosen] : [])].filter((tag) => !spoken.includes(tag)))
  return [...byName(spoken), ...byName([...others])]
}
