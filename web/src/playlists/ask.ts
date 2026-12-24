import { text } from '../language.ts'
import type { NameQuestion } from '../list/name-sheet.tsx'
import { lastFirstNumber, longestPlaylistName, playlistName, refusedPlaylistName, type ShownPlaylist } from '../shared/shared.mjs'

/** Why no playlist can be called what was typed, beside those that are there, as the TV says it. */
function refusal(typed: string, others: ShownPlaylist[]): string | null {
  switch (refusedPlaylistName(playlistName(typed), others.map(({ name }) => name)) ?? null) {
    case null:
      return null
    case 'empty':
      return text('ask_name_missing')
    case 'too_long':
      return text('ask_name_too_long', longestPlaylistName.get())
    default:
      return text('ask_playlist_taken')
  }
}

/** The name of one made with the channel called `channel`, or empty. */
export function newPlaylist(channel: string | null, playlists: ShownPlaylist[]): NameQuestion {
  let number = 1
  while (refusal(text('ask_playlist_default', number), playlists)) number++
  return {
    title: text(channel === null ? 'menu_new_playlist' : 'ask_playlist_with_channel'),
    about: channel,
    label: text('ask_playlist_name'),
    proposed: text('ask_playlist_default', number),
    isToReplace: true,
    hasOriginal: false,
    refuse: (typed) => refusal(typed, playlists),
  }
}

export const renamePlaylist = (its: ShownPlaylist, playlists: ShownPlaylist[]): NameQuestion => ({
  title: text('menu_rename_playlist'),
  about: null,
  label: text('ask_playlist_name'),
  proposed: its.name,
  isToReplace: false,
  hasOriginal: false,
  refuse: (typed) => refusal(typed, playlists.filter(({ id }) => id !== its.id)),
})

/** What was typed as a number of channel, null when it is none. */
export function numberTyped(typed: string): number | null {
  const number = /^\s*\d{1,9}\s*$/.test(typed) ? Number(typed) : 0
  return number >= 1 && number <= lastFirstNumber.get() ? number : null
}

export const firstNumber = ({ name, firstNumber }: ShownPlaylist): NameQuestion => ({
  title: text('ask_first_number'),
  about: name,
  label: text('ask_first_number_label'),
  proposed: `${firstNumber}`,
  isToReplace: true,
  hasOriginal: false,
  isNumber: true,
  refuse: (typed) => (numberTyped(typed) === null ? text('ask_first_number_invalid') : null),
})
