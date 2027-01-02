import { text } from '../language.ts'
import type { Press, Pressed } from '../remote.ts'
import { Remote, type RemoteCell, type RemoteSetting } from '../shared/shared.mjs'

// What the app calls the keys of a remote, its screens and what they do: RemoteNames.kt.

/** By the code that Android gives a key. */
const keyNames = {
  19: 'settings_remote_key_up',
  20: 'settings_remote_key_down',
  21: 'settings_remote_key_left',
  22: 'settings_remote_key_right',
  23: 'settings_remote_key_ok',
  4: 'settings_remote_key_back',
  166: 'settings_remote_key_channel_up',
  167: 'settings_remote_key_channel_down',
  172: 'settings_remote_key_guide',
  84: 'settings_remote_key_search',
  85: 'settings_remote_key_play_pause',
  183: 'settings_remote_key_red',
  184: 'settings_remote_key_green',
  185: 'settings_remote_key_yellow',
  186: 'settings_remote_key_blue',
  82: 'settings_remote_key_menu',
  89: 'settings_remote_key_rewind',
  90: 'settings_remote_key_forward',
  126: 'settings_remote_key_play',
  127: 'settings_remote_key_pause',
  86: 'settings_remote_key_stop',
  165: 'settings_remote_key_info',
  130: 'settings_remote_key_record',
  175: 'settings_remote_key_subtitles',
  229: 'settings_remote_key_last',
} as const

/** Those that are always shown, in the order of the TV. */
export const usualKeys: readonly number[] = [19, 20, 21, 22, 23, 4, 166, 167, 172, 84, 85, 183, 184, 185, 186]
const digits = Array.from({ length: 10 }, (_, digit) => 7 + digit)
/** Those that have a name, and are shown once they are asked for. */
export const otherKeys: readonly number[] = [82, 89, 90, 126, 127, 86, 165, 130, 175, 229, ...digits]
/** The colours that some keys are called by. */
export const keyColours: Record<number, string> = { 183: '#d6452f', 184: '#2f9e5a', 185: '#d9b21f', 186: '#3b76d6' }

export function keyName(key: number): string {
  if (digits.includes(key)) return `${key - digits[0]!}`
  return Object.hasOwn(keyNames, key) ? text(keyNames[key as keyof typeof keyNames]) : text('settings_remote_key_other', key)
}

const screenNames = {
  live: 'remote_live',
  'live.overlay': 'remote_live_overlay',
  'live.channels': 'remote_live_channels',
  guide: 'remote_guide',
  browse: 'remote_browse',
  'vod.browse': 'remote_vod_browse',
  'vod.player': 'remote_vod_player',
  multiview: 'remote_multiview',
  settings: 'remote_settings',
  'live.timeshift': 'remote_live_timeshift',
} as const
/** Every screen when null; the code of one that this version has no name for. */
export const screenName = (context: string | null): string =>
  context === null ? text('remote_everywhere') : Object.hasOwn(screenNames, context) ? text(screenNames[context as keyof typeof screenNames]) : context

const pressNames = { SHORT: 'settings_remote_short', LONG: 'settings_remote_long', DOUBLE: 'settings_remote_double' } as const satisfies Record<Pressed, string>
export const pressName = (gesture: Pressed): string => text(pressNames[gesture])

/** The name of each action, then a shorter one for those that a cell would cut. */
const actionNames = {
  NEXT_CHANNEL: ['remote_do_next_channel', 'remote_do_next_channel'],
  PREVIOUS_CHANNEL: ['remote_do_previous_channel', 'remote_do_previous_channel_short'],
  LAST_CHANNEL: ['remote_do_last_channel', 'remote_do_last_channel'],
  GUIDE: ['remote_do_guide', 'remote_do_guide'],
  // There is no smaller guide: both open the same one.
  MINI_GUIDE: ['remote_do_guide', 'remote_do_guide'],
  CHANNEL_LIST: ['remote_do_channel_list', 'remote_do_channel_list'],
  FAVORITES: ['remote_do_favorites', 'remote_do_favorites'],
  ADD_TO_FAVORITES: ['remote_do_add_to_favorites', 'remote_do_add_to_favorites_short'],
  NEXT_GROUP: ['remote_do_next_group', 'remote_do_next_group'],
  PREVIOUS_GROUP: ['remote_do_previous_group', 'remote_do_previous_group_short'],
  MULTIVIEW: ['remote_do_multiview', 'remote_do_multiview'],
  PAUSE_LIVE: ['remote_do_pause_live', 'remote_do_pause_live'],
  SEEK_BACK: ['remote_do_seek_back', 'remote_do_seek_back'],
  SEEK_FORWARD: ['remote_do_seek_forward', 'remote_do_seek_forward'],
  AUDIO_TRACK: ['remote_do_audio_track', 'remote_do_audio_track'],
  SUBTITLES: ['remote_do_subtitles', 'remote_do_subtitles'],
  ASPECT_RATIO: ['remote_do_aspect_ratio', 'remote_do_aspect_ratio_short'],
  RECORD: ['remote_do_record', 'remote_do_record'],
  SEARCH: ['remote_do_search', 'remote_do_search'],
  PROGRAM_INFO: ['remote_do_program_info', 'remote_do_program_info_short'],
  SWITCH_PROFILE: ['remote_do_switch_profile', 'remote_do_switch_profile_short'],
  MENU: ['remote_do_menu', 'remote_do_menu'],
  NUMBER_ENTRY: ['remote_do_number_entry', 'remote_do_number_entry_short'],
  NONE: ['remote_do_none', 'remote_do_none'],
  NAVIGATE: ['remote_do_navigate', 'remote_do_navigate'],
  INFO_BANNER: ['remote_do_info_banner', 'remote_do_info_banner_short'],
  HIDE_OVERLAY_OR_CHANNEL_LIST: ['remote_do_hide_or_list', 'remote_do_hide_or_list_short'],
  EXIT: ['remote_do_exit', 'remote_do_exit'],
  COLUMN_LEFT: ['remote_do_column_left', 'remote_do_column_left_short'],
  COLUMN_RIGHT: ['remote_do_column_right', 'remote_do_column_right_short'],
  PLAY_CHANNEL: ['remote_do_play_channel', 'remote_do_play_channel'],
  CLOSE_CHANNEL_LIST: ['remote_do_close_list', 'remote_do_close_list'],
  // The sheet of the programme is another press away.
  PLAY_OR_PROGRAM_DETAILS: ['remote_do_watch', 'remote_do_watch'],
  REMINDER_OR_RECORD: ['remote_do_reminder_or_record', 'remote_do_reminder_or_record'],
  BACK_TO_LIVE: ['remote_do_back_to_live', 'remote_do_back_to_live'],
  SHOW_PLAYBACK_BAR: ['remote_do_playback_bar', 'remote_do_playback_bar_short'],
  PLAY_PAUSE: ['remote_do_play_pause', 'remote_do_play_pause_short'],
  NEXT_EPISODE: ['remote_do_next_episode', 'remote_do_next_episode_short'],
  PREVIOUS_EPISODE: ['remote_do_previous_episode', 'remote_do_previous_episode_short'],
  STOP: ['remote_do_stop', 'remote_do_stop'],
  SEEK_TO_PERCENT: ['remote_do_seek_to_percent', 'remote_do_seek_to_percent_short'],
  GO_BACK: ['remote_do_go_back', 'remote_do_go_back'],
  QUIT: ['remote_do_quit', 'remote_do_quit'],
  QUALITIES: ['remote_do_qualities', 'remote_do_qualities'],
} as const satisfies Record<string, readonly [string, string]>

/** What a replay does not do as the other screens: it goes by minutes. */
const replayNames = { SEEK_BACK: 'live_replay_back', SEEK_FORWARD: 'live_replay_forward' } as const

/** The name of an action, on a screen or on any; its code, as the file has it, when this version has none. */
export const actionName = (action: string, isShort = false, context: string | null = null): string =>
  context === 'live.timeshift' && Object.hasOwn(replayNames, action) ? text(replayNames[action as keyof typeof replayNames]) : Object.hasOwn(actionNames, action) ? text(actionNames[action as keyof typeof actionNames][isShort ? 1 : 0]) : action

/** A press in full: the key, the screen, the way it is pressed. */
export const pressTitle = ({ context, key, gesture }: Press): string => [keyName(key), screenName(context), pressName(gesture)].join(' · ')

const cellOf = (settings: RemoteSetting[], { context, key, gesture }: Press): RemoteCell => new Remote(settings).cell(context, key, gesture)

/** What a press does, as the TV says it: null for nothing. */
export function doesName(remote: Remote, { context, key, gesture }: Press, isShort = false): string | null {
  const cell = remote.cell(context, key, gesture)
  if (cell.action != null) return actionName(cell.action, isShort, context)
  // The one key that is kept everywhere without doing the same on every screen is a long Back.
  return cell.isProtected ? text(isShort ? 'remote_do_back_to_live_or_quit_short' : 'remote_do_back_to_live_or_quit') : null
}

/** What was set for a press; or, when nothing was, what it does without: the way to take a setting away is called so. */
export function setName(settings: RemoteSetting[], press: Press, action: string | null): string {
  if (action !== null) return actionName(action, false, press.context)
  if (press.context === null) return text('settings_remote_unset')
  const without = settings.filter(({ context = null, key, gesture }) => context !== press.context || key !== press.key || gesture !== press.gesture)
  return text('settings_remote_default', doesName(new Remote(without), press) ?? text('settings_remote_free'))
}

/** What is to be known before anything is chosen for a press. */
export function noteOf(settings: RemoteSetting[], press: Press, isThere: boolean): string | null {
  const cell = cellOf(settings, press)
  if (cell.isProtected) return text('settings_remote_protected')
  if (press.context === null) return text('settings_remote_everywhere_about')
  if (!isThere) return text('settings_remote_later')
  if (press.gesture === 'DOUBLE' && cellOf(settings, { ...press, gesture: 'SHORT' }).action === 'NAVIGATE') return text('settings_remote_double_lost')
  if (press.gesture !== 'SHORT' || cell.action !== 'NONE') return null
  const alone = settings.filter(({ key, gesture }) => key !== press.key || gesture === 'SHORT')
  return cellOf(alone, press).action === 'NONE' ? null : text('settings_remote_short_lost')
}
