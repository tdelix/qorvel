import { languages } from '../language.ts'
import { backgrounds } from '../shared/shared.mjs'

/** What a setting holds; null when nothing is chosen, which leaves the choice to the device. */
export type SettingValue = string | number | null

const subtitles = 'subtitle_languages'
/** Under `own/` the empty text says that nothing is chosen, for a cleared field says that the device keeps nothing for itself. */
const nothingChosen = ''
/** What says "no subtitles" there; the profile that all share says it by an empty text. */
const noSubtitles = 'none'

/** What a device takes from the others, in UTF-8. */
const mostTextBytes = 1024
const languageTag = /^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$/

const among =
  (...codes: string[]) =>
  (value: string | number): boolean =>
    codes.includes(value as string)
const isFlag = (value: string | number): boolean => value === 0 || value === 1
const areLanguages = (value: string | number): boolean => typeof value === 'string' && value.split(',').every((tag) => languageTag.test(tag))

/** Which values a device has for each setting that it may keep for itself: the same ones as `Setting.takes` of the app. */
const taken: Record<string, (value: string | number) => boolean> = {
  ui_language: (value) => typeof value === 'string' && languageTag.test(value) && languages.some((name) => name === value.split('-')[0]!.toLowerCase()),
  audio_languages: areLanguages,
  [subtitles]: areLanguages,
  accent: (value) => typeof value === 'string' && /^#[0-9a-f]{6}$/.test(value),
  background: among(...backgrounds.get().map(({ code }) => code)),
  ranking: among('country', 'theme', 'country_theme'),
  group_mode: among('provider', 'country', 'global'),
  group_variants: isFlag,
  simple_names: isFlag,
  show_numbers: isFlag,
}

/** Whether a device takes `value` as its own of setting `key`. The empty text is the choice of no subtitles, and no value of any other setting. */
export function isOwnValue(key: string, value: SettingValue): boolean {
  const takes = Object.hasOwn(taken, key) ? taken[key] : undefined
  if (!takes) return false
  if (value === null || (value === '' && key === subtitles)) return true
  return takes(value) && (typeof value !== 'string' || new TextEncoder().encode(value).length <= mostTextBytes)
}

/** `value` as the record of a device says it. */
export function ownWritten(key: string, value: SettingValue): string | number {
  if (value === null) return nothingChosen
  return value === '' && key === subtitles ? noSubtitles : value
}

/** What `ownWritten` was given. */
export function ownRead(key: string, written: string | number): SettingValue {
  if (written === nothingChosen) return null
  return written === noSubtitles && key === subtitles ? '' : written
}
