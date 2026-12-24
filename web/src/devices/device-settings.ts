import type { Change } from '../changes.ts'
import { nameInClocks } from '../clock.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { isOfChild } from '../list/item-menu.ts'
import { readClock, readItem, settingsRegistry, type FieldWrite, type Overlay } from '../shared/shared.mjs'
import { isOwnValue, ownRead, ownWritten, type SettingValue } from './own-values.ts'

/** The values that a device says it can have for a setting: one of some, a number within bounds, or a file of a format. */
export type Choices = { among: string[] } | { from: number; to: number } | { format: number }

/**
 * What became of the value that is shown: `waiting` as long as the device has not answered another one that wrote it, whatever left this one; then `applied`,
 * or `refused`, which goes with the value the device has kept. `settled` when the device chose it, or when nobody did.
 */
export type Standing = 'settled' | 'waiting' | 'applied' | 'refused'

/**
 * A setting of one device alone. `value` is null when nothing is chosen there, and when what is chosen is not to be shown: `isUnknown` then. Whoever is in
 * the vault may write anything there, and a later app has values of its own.
 */
export type DeviceSetting = { key: string; heading: string | null; choices: Choices; value: SettingValue; isUnknown: boolean; standing: Standing }

/** Which engine plays a channel on a device; `channel` is its identifier in the lists, and `value` null for an engine that the device does not say it has. */
export type ChannelEngine = { channel: string; value: string | null; standing: Standing }

/** A setting of a profile on one device: the value there, and the one that the devices share, each null and said unknown as in `DeviceSetting`. */
export type OwnSetting = {
  key: string
  heading: string | null
  isOwn: boolean
  value: SettingValue
  isUnknown: boolean
  shared: SettingValue
  isSharedUnknown: boolean
  standing: Standing
}

/** What a device says of itself. `renderLevel` is measured there. */
export type Card = { model: string | null; appVersion: string | null; renderLevel: string | null }

/** Changes to write, and those that take them back. */
export type Edit = { changes: Change[]; undo: Change[] }

type Known = { key: string; heading: string | null; field: string | null; place?: string }

/** The one that is chosen for each channel, under its key, a dot and the channel. */
const engine = 'engine'
/** A device takes no more channels of one source. */
const mostChannelsOfASource = 1_000

let known: Known[] | undefined
const registry = (): Known[] => (known ??= (JSON.parse(settingsRegistry()) as { settings: Known[] }).settings)

const isInteger = (value: unknown): value is number => Number.isSafeInteger(value)

/** The source of a channel, by its identifier in the lists; null for anything else. */
function sourceOf(channel: string): string | null {
  const item = readItem(channel)
  return item?.type === 'channel' && item.id === channel ? (item.parts[0] ?? null) : null
}

/** Null for a form that this version does not know. */
function readChoices(said: unknown): Choices | null {
  if (typeof said !== 'object' || said === null) return null
  const { among, from, to, format } = said as Record<string, unknown>
  if (Array.isArray(among)) return among.length > 0 && among.every((code) => typeof code === 'string') ? { among } : null
  if (isInteger(from) && isInteger(to)) return from <= to ? { from, to } : null
  return isInteger(format) ? { format } : null
}

/** Whether a device takes `value` as it is. One out of its bounds it would bring back within them: here it is no choice. */
function isAmong(choices: Choices, value: SettingValue): boolean {
  if ('among' in choices) return choices.among.includes(value as string)
  return 'from' in choices && isInteger(value) && value >= choices.from && value <= choices.to
}

/** `value` as it is shown: nothing of one that is not `known`. */
const shown = (value: SettingValue, known: boolean) => (value === null || known ? { value, isUnknown: false } : { value: null, isUnknown: true })

function readSettings(text: SettingValue): Map<string, Choices> | null {
  if (typeof text !== 'string') return null
  try {
    const said: unknown = JSON.parse(text)
    if (typeof said !== 'object' || said === null || Array.isArray(said)) return null
    return new Map(
      Object.entries(said).flatMap(([key, one]) => {
        const choices = readChoices(one)
        return choices ? [[key, choices]] : []
      }),
    )
  } catch {
    return null
  }
}

/** The settings of the devices as `state` holds them, read at once. What is written is for them to apply and to answer: nothing is applied before `Standing` says so. */
export class DeviceSettings {
  private readonly records = new Map<string, Map<string, FieldWrite>>()

  /** Whether the profile that is open is one of a child: it reads the settings of the devices, and changes none. */
  readonly isOfChild: boolean

  /** `opened` is the profile that this browser shows, whichever one the settings asked for are of. */
  constructor(private readonly state: Overlay, opened: string) {
    this.isOfChild = isOfChild(state, opened)
    for (const write of state.writes) {
      if (!/^(device|profile|layout)\//.test(write.record)) continue
      const record = this.records.get(write.record)
      if (record) record.set(write.field, write)
      else this.records.set(write.record, new Map([[write.field, write]]))
    }
  }

  /** Null for a device whose app says nothing of itself: it is too old to be set from elsewhere. */
  card(device: Identifier): Card | null {
    if (!this.choices(device)) return null
    const about = (name: string) => {
      const value = this.held(`device/${device}`, `about/${name}`)
      return typeof value === 'string' ? value : null
    }
    return { model: about('model'), appVersion: about('app_version'), renderLevel: about('render_level') }
  }

  /** Those that the app of the device has and that this version knows; the engines are apart, in `engines`. */
  settings(device: Identifier): DeviceSetting[] {
    const choices = this.choices(device)
    return registry().flatMap(({ key, heading, field }) => {
      const one = field === 'set' && key !== engine ? choices?.get(key) : undefined
      if (!one) return []
      const chosen = this.held(`device/${device}`, `set/${key}`)
      return [{ key, heading, choices: one, ...shown(chosen, isAmong(one, chosen)), standing: this.standing(device, `set/${key}`) }]
    })
  }

  /** How many values the device has not answered for yet, whatever they are of. */
  waiting(device: Identifier): number {
    return [...(this.records.get(`device/${device}`)?.keys() ?? [])].filter((field) => /^(set|own)\//.test(field) && this.standing(device, field) === 'waiting').length
  }

  /** What the device can play a channel with; empty when it cannot be told which. */
  engineChoices(device: Identifier): string[] {
    const choices = this.choices(device)?.get(engine)
    return choices && 'among' in choices ? choices.among : []
  }

  /** The channels that the device has a choice for. */
  engines(device: Identifier): ChannelEngine[] {
    const start = `set/${engine}.`
    const choices = this.engineChoices(device)
    return [...(this.records.get(`device/${device}`) ?? [])].flatMap(([field, { value }]) => {
      const channel = field.startsWith(start) ? field.slice(start.length) : null
      if (channel === null || typeof value !== 'string' || sourceOf(channel) === null) return []
      return [{ channel, value: choices.includes(value) ? value : null, standing: this.standing(device, field) }]
    })
  }

  /** The settings of `profile` that a device may keep for itself, as this one has them. */
  own(device: Identifier, profile: string): OwnSetting[] {
    return registry().flatMap(({ key, heading }) => {
      const record = this.sharedRecord(profile, key)
      if (record === null) return []
      const field = `own/${record}/${key}`
      const kept = this.held(`device/${device}`, field)
      const read = (value: SettingValue) => shown(value, isOwnValue(key, value))
      const shared = read(this.held(record, key))
      const here = kept === null ? shared : read(ownRead(key, kept))
      return [{ key, heading, isOwn: kept !== null, ...here, shared: shared.value, isSharedUnknown: shared.isUnknown, standing: this.standing(device, field) }]
    })
  }

  /** Those of `devices` that keep a value of their own of setting `key` of `profile`: a change of the shared one does nothing there. */
  keepers(devices: Identifier[], profile: string, key: string): Identifier[] {
    const record = this.sharedRecord(profile, key)
    return record === null ? [] : devices.filter((device) => this.held(`device/${device}`, `own/${record}/${key}`) !== null)
  }

  /** Gives the device `value` for one of its `settings`, null to leave the choice to it. Null when it cannot have it, or has it already. */
  set(device: Identifier, key: string, value: SettingValue): Edit | null {
    const setting = this.settings(device).find((one) => one.key === key)
    // What the keys of a remote do is a file with rules of its own: it is not written from here.
    if (!setting || 'format' in setting.choices || (value !== null && !isAmong(setting.choices, value))) return null
    return this.edit(device, [[`set/${key}`, value]])
  }

  /** Has the device play `channels` with one of its `engineChoices`, null to leave the choice to it. All of them, or none. */
  setEngine(device: Identifier, channels: string[], value: string | null): Edit | null {
    const choices = this.engineChoices(device)
    if (choices.length === 0 || (value !== null && !choices.includes(value))) return null
    const sources = new Set(this.state.sources.map(({ id }) => id))
    const taken = new Map<string, Set<string>>()
    const take = (channel: string, source: string) => taken.set(source, (taken.get(source) ?? new Set()).add(channel))
    for (const { channel } of this.engines(device)) take(channel, sourceOf(channel)!)
    for (const channel of channels) {
      const source = sourceOf(channel)
      if (source === null || !sources.has(source)) return null
      if (value === null || taken.get(source)?.has(channel)) continue
      take(channel, source)
      if (taken.get(source)!.size > mostChannelsOfASource) return null
    }
    return this.edit(device, [...new Set(channels)].map((channel) => [`set/${engine}.${channel}`, value]))
  }

  /** The device keeps settings `keys` of `profile` for itself from now on, with the values that the devices share. All of them, or none. */
  keepOwn(device: Identifier, profile: string, keys: string[]): Edit | null {
    const asked = this.own(device, profile).filter(({ key }) => keys.includes(key))
    const shared = asked.filter(({ isOwn }) => !isOwn)
    if (asked.length < new Set(keys).size || shared.some((one) => one.isSharedUnknown)) return null
    return this.editOwn(device, profile, shared.map((one) => [one.key, ownWritten(one.key, one.shared)]))
  }

  /** Gives the device a value of its own; null for the choice of nothing, and the empty text for no subtitles. Null when it cannot have it, or has it already. */
  setOwn(device: Identifier, profile: string, key: string, value: SettingValue): Edit | null {
    return isOwnValue(key, value) ? this.editOwn(device, profile, [[key, ownWritten(key, value)]]) : null
  }

  /** The device takes again the values that the devices share of settings `keys`. */
  follow(device: Identifier, profile: string, keys: string[]): Edit | null {
    return this.editOwn(device, profile, keys.map((key) => [key, null]))
  }

  private editOwn(device: Identifier, profile: string, values: [key: string, written: SettingValue][]): Edit | null {
    // A device waits for a profile that it does not know: it would never answer for one that is gone.
    if (!this.choices(device) || !this.state.profiles.some(({ id }) => id === profile)) return null
    const fields: [string, SettingValue][] = []
    for (const [key, value] of values) {
      const record = this.sharedRecord(profile, key)
      if (record === null) return null
      fields.push([`own/${record}/${key}`, value])
    }
    return this.edit(device, fields)
  }

  private edit(device: Identifier, values: [field: string, value: SettingValue][]): Edit | null {
    if (this.isOfChild) return null
    const record = `device/${device}`
    const changed = values.map(([field, value]) => ({ record, field, value, former: this.held(record, field) })).filter(({ value, former }) => value !== former)
    if (changed.length === 0) return null
    return { changes: changed.map(({ record, field, value }) => ({ record, field, value })), undo: changed.map(({ record, field, former }) => ({ record, field, value: former })) }
  }

  /** The record that the devices share setting `key` of `profile` in; null when no device may have a value of its own. */
  private sharedRecord(profile: string, key: string): string | null {
    const setting = registry().find((one) => one.key === key)
    if (setting?.field !== 'own') return null
    const place = setting.place ?? (setting.heading === 'lists' ? 'layout' : 'profile')
    return place === 'layout' || place === 'profile' ? `${place}/${profile.replaceAll('%', '%25').replaceAll('/', '%2F')}` : null
  }

  private choices(device: Identifier): Map<string, Choices> | null {
    return readSettings(this.held(`device/${device}`, 'about/settings'))
  }

  private held(record: string, field: string): SettingValue {
    const value: unknown = this.records.get(record)?.get(field)?.value
    return typeof value === 'string' || typeof value === 'number' ? value : null
  }

  private standing(device: Identifier, field: string): Standing {
    const fields = this.records.get(`device/${device}`)
    const write = fields?.get(field)
    if (!write) return 'settled'
    const answer = fields?.get(`ack/${field}`)
    const [, clock, result] = /^(.*)\/(applied|refused)$/.exec(typeof answer?.value === 'string' ? answer.value : '') ?? []
    const isAnswered = clock?.replaceAll('%2F', '/').replaceAll('%25', '%') === write.clock
    // With its answer the device told what it has instead of what was asked.
    if (isAnswered || (result && answer?.clock === write.clock)) return result as Standing
    return readClock(write.clock)?.device === nameInClocks(device) ? 'settled' : 'waiting'
  }
}
