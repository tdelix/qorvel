import { headings as ofProfile } from '../settings/controls.tsx'

/** The headings, in the order they are shown, by their name in the registry. */
export const headings = {
  ...ofProfile,
  picture: 'site_device_picture',
  remote: 'settings_section_buttons',
  app: 'settings_section_application',
} as const

/** What each setting of a profile is called by the button that keeps it on the device. */
export const ownTitles: Record<string, 'settings_app_language' | 'settings_audio' | 'settings_subtitles' | 'settings_colors_accent' | 'settings_colors_background' | 'settings_ranking' | 'groups_title' | 'settings_qualities' | 'settings_short_names' | 'settings_numbers'> = {
  ui_language: 'settings_app_language',
  audio_languages: 'settings_audio',
  subtitle_languages: 'settings_subtitles',
  accent: 'settings_colors_accent',
  background: 'settings_colors_background',
  ranking: 'settings_ranking',
  group_mode: 'groups_title',
  group_variants: 'settings_qualities',
  simple_names: 'settings_short_names',
  show_numbers: 'settings_numbers',
}
