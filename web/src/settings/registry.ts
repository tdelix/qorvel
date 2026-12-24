import { settingsRegistry } from '../shared/shared.mjs'

/** What the screens read of the registry of the app; `place` is the record a setting is written in, `heading` what it is shown under. */
type Setting = { key: string; type: 'text' | 'integer' | 'flag'; allowed: string[]; place: 'setting' | 'profile' | 'layout'; heading: string | null }

const { settings } = JSON.parse(settingsRegistry()) as { settings: Setting[] }

/** The headings, each with the keys of the settings that a profile shares with all its devices, in the order of the app. */
export const ofProfile: ReadonlyMap<string, string[]> = settings
  .filter(({ allowed, heading }) => heading !== null && allowed.includes('profile'))
  .reduce((found, { heading, key }) => found.set(heading!, [...(found.get(heading!) ?? []), key]), new Map<string, string[]>())
