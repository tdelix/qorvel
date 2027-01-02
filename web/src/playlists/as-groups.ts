import { text } from '../language.ts'
import type { EffectiveList } from '../list/effective-list.ts'
import type { ShownChannel, ShownGroup, ShownPlaylist } from '../shared/shared.mjs'

/** The playlists as groups of the list, for them to be drawn and moved as those are: each by the identifier of its playlist, its lines with the numbers they have there. */
export function asGroups({ playlists, groups, sources }: Pick<EffectiveList, 'playlists' | 'groups' | 'sources'>): ShownGroup[] {
  const known = new Map(groups.flatMap(({ channels }) => channels.map((channel) => [channel.id, channel] as const)))
  const sourceOf = (id: string) => sources.find((source) => source.id === id.split('/')[1])
  return playlists.map(({ id, name, channels }) => {
    const isMixed = new Set(channels.map(({ channel }) => sourceOf(channel)?.id)).size > 1
    const lines = channels.map(({ channel, number, name = null, missing }) => {
      const its = known.get(channel)
      const source = sourceOf(channel)
      const quality = its?.quality ?? its?.mark ?? null
      // A provider is not said to have dropped a channel as long as what it delivers is not here.
      const about = missing ? text(source && source.state !== 'ready' ? 'site_playlist_not_read' : 'playlist_missing') : [isMixed ? source?.name : null, quality].filter(Boolean).join(' · ')
      return { id: channel, source: source?.id ?? '', key: '', name: name ?? text('playlist_missing_unnamed'), number, country: null, theme: null, qualities: [], quality: null, mark: about || null, logo: null }
    })
    return { grouping: null, id, name, channels: lines as ShownChannel[] } as ShownGroup
  })
}

/** Those of `lines` that `playlist` does not have, each by the channel that leads it. */
export function lackedBy({ channels }: ShownPlaylist, lines: string[]): string[] {
  const its = new Set(channels.map(({ channel }) => channel))
  return lines.filter((id) => !its.has(id))
}
