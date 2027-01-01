import { settingsRegistry } from '../shared/shared.mjs'

/** What the screens read of the registry of the app; `place` is the record a setting is written in, `heading` what it is shown under. */
type Setting = { key: string; type: 'text' | 'integer' | 'flag'; allowed: string[]; place: 'setting' | 'profile' | 'layout'; heading: string | null }

const { settings } = JSON.parse(settingsRegistry()) as { settings: Setting[] }

/** The keys of those that a profile shares with all its devices in this record of its own, as the app shows them in its settings: its name, its PIN and its age limit are none. */
export const settingsIn = (place: 'profile' | 'layout'): ReadonlySet<string> => shared[place]
const sharedIn = (place: Setting['place']) => new Set(settings.filter((one) => one.place === place && one.heading !== null && one.allowed.includes('profile')).map(({ key }) => key))
const shared = { profile: sharedIn('profile'), layout: sharedIn('layout') }

/** The headings, each with the keys of the settings that a profile shares with all its devices, in the order of the app. */
export const ofProfile: ReadonlyMap<string, string[]> = settings
  .filter(({ allowed, heading }) => heading !== null && allowed.includes('profile'))
  .reduce((found, { heading, key }) => found.set(heading!, [...(found.get(heading!) ?? []), key]), new Map<string, string[]>())
