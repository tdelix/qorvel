import { number, percent, plural, text } from '../language.ts'
import type { Choice } from '../settings/controls.tsx'
import type { Choices, DeviceSetting } from './device-settings.ts'
import type { SettingValue } from './own-values.ts'

/** Whoever is in the vault may write the bounds that a device says: no more values than this are drawn from them. */
const mostValues = 20

type Shown = {
  title(): string
  about(): string
  /** The name of a value; null for one that this version has no words for, which is not offered. */
  name(value: string | number): string | null
  /** Between two values within bounds, 1 unless it says so. */
  step?: number
  /** The value that a device goes by when nothing is chosen, for a setting that has a name for it. */
  original?: string
}

const levels = { auto: 'settings_level_automatic', light: 'settings_level_light', standard: 'settings_level_standard', rich: 'settings_level_rich' } as const
const startScreens = { list: 'start_screen_list', guide: 'start_screen_guide', last_channel: 'start_screen_last_channel', where_i_was: 'start_screen_where_i_was' } as const
const channels = { stable: 'settings_off', test: 'settings_on' } as const

const among =
  <Key extends Parameters<typeof text>[0]>(names: Record<string, Key>) =>
  (value: string | number): string | null =>
    Object.hasOwn(names, value) ? (text as (key: Key) => string)(names[value]!) : null
const numbered = (name: (value: number) => string) => (value: string | number) => (typeof value === 'number' ? name(value) : null)

/** The settings of a device that this site has words for, by their key. The keys of a remote and the engine of each channel have screens of their own. */
const shown: Record<string, Shown> = {
  render_setting: { title: () => text('settings_effects'), about: () => text('settings_effects_about'), name: among(levels), original: 'auto' },
  screen_margin: { title: () => text('settings_margin'), about: () => text('settings_margin_about'), name: numbered(percent) },
  double_press_millis: { title: () => text('settings_double_press'), about: () => text('settings_double_press_about'), name: numbered((value) => text('settings_double_press_value', number(value))), step: 100 },
  idle_stop_hours: { title: () => text('settings_idle_stop'), about: () => text('settings_idle_stop_about'), name: numbered((value) => (value === 0 ? text('settings_off') : plural('settings_idle_stop_hours', value))) },
  start_screen: { title: () => text('settings_start_screen'), about: () => text('settings_start_screen_about'), name: among(startScreens) },
  update_channel: { title: () => text('settings_previews'), about: () => text('settings_previews_about'), name: among(channels) },
}

/** What a device measured of itself, as it is named; null for what this version does not know. */
export const levelName = (code: string | null): string | null => (code === null || code === 'auto' ? null : among(levels)(code))

/** A setting as its line and its choices are drawn. `current` is the text of the value in use, and `valueOf` what a text of a choice stands for. */
export type Offer = { title: string; about: string; current: string | null; choices: Choice[]; valueOf(choice: string | null): SettingValue }

/** Nothing is chosen, and what is chosen has no name here: neither is a value of any setting. */
const [original, unknown] = [null, '?']

function valuesOf(choices: Choices, step: number): (string | number)[] {
  if ('among' in choices) return choices.among
  if (!('from' in choices)) return []
  const { from, to } = choices
  return Array.from({ length: Math.min(mostValues, Math.floor((to - from) / step) + 1) }, (_, at) => from + at * step)
}

/** Null for a setting that this site has nothing to show of. `level` is what the device measured, for the choice that goes by it. */
export function offerOf({ key, choices, value, isUnknown }: DeviceSetting, level: string | null): Offer | null {
  const its = Object.hasOwn(shown, key) ? shown[key]! : null
  if (!its) return null
  const values = valuesOf(choices, its.step ?? 1)
  // One in use between two of those that are offered stays one of them.
  if (typeof value === 'number' && !values.includes(value)) values.push(value)
  const offered = values.flatMap((one): Choice[] => {
    const name = its.name(one)
    if (name === null) return []
    const isMeasured = key === 'render_setting' && one === 'auto' && level !== null
    return [{ value: `${one}`, name: isMeasured ? text('settings_level_automatic_now', level) : name }]
  })
  if (offered.length === 0) return null
  const isNamed = its.original !== undefined && values.includes(its.original)
  const current = isUnknown || (value !== null && its.name(value) === null) ? unknown : value === null ? (isNamed ? its.original! : original) : `${value}`
  return {
    title: its.title(),
    about: its.about(),
    current,
    choices: isNamed ? offered : [{ value: original, name: text('site_device_original') }, ...offered],
    valueOf: (choice) => values.find((one) => `${one}` === choice) ?? null,
  }
}

/** What the value that is in use is called. */
export const nameNow = ({ current, choices }: Offer): string => (current === unknown ? text('site_device_unknown') : choices.find(({ value }) => value === current)!.name)

export const hasName = ({ current }: Offer): boolean => current !== unknown
