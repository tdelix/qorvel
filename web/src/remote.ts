import { Remote, remoteScreens, RemoteSetting } from './shared/shared.mjs'

/** The file of a remote, as the TV exports and imports it (RemoteMappingFile). */
export type RemoteFile = {
  format: 1
  overrides: { context: string; key: number; gesture: string; action: string }[]
  global: { key: number; gesture: string; action: string }[]
}

export const remoteFormat = 1
/** What a device takes, in UTF-8. */
const mostFileBytes = 64 * 1024

/** How a key is pressed, in the order of the TV. */
export const presses = ['SHORT', 'LONG', 'DOUBLE'] as const
export type Pressed = (typeof presses)[number]
/** A key pressed on one screen, or on all of them when `context` is null. */
export type Press = { context: string | null; key: number; gesture: Pressed }

/** The file that holds [settings]: those of one screen, then those of every screen. */
export const remoteFile = (settings: RemoteSetting[]): string => {
  const file: RemoteFile = { format: 1, overrides: [], global: [] }
  for (const { context, key, gesture, action } of settings) {
    if (context == null) file.global.push({ key, gesture, action })
    else file.overrides.push({ context, key, gesture, action })
  }
  return JSON.stringify(file)
}

/** Whether a device takes a file of that length. */
export const isWithinSize = (text: string): boolean => new TextEncoder().encode(text).length <= mostFileBytes

/** Why a file is not taken, as the TV tells it: `kept` for a key that keeps its role, `twice` for one that is set two times. */
export type Refusal = { why: 'unreadable' | 'long' } | { why: 'format'; format: number } | { why: 'name'; name: string } | { why: 'twice' | 'kept'; setting: RemoteSetting }

/** What a file sets. `leftOut` are the keys that keep their role: the file is taken without them. */
export type RemoteRead = { settings: RemoteSetting[]; leftOut: RemoteSetting[] } | { refused: Refusal }

/** Names of former versions, read as the ones that took their place. */
const renamed: Record<string, string> = { NEXT_COUNTRY: 'NEXT_GROUP', PREVIOUS_COUNTRY: 'PREVIOUS_GROUP' }
const contexts: ReadonlySet<string> = new Set(remoteScreens().map(({ id }) => id))
/** The one key that a file is taken without: it was free in those of before it was the way out of the app. */
const back = 4

const isRecord = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null && !Array.isArray(value)
const hasOnly = (value: Record<string, unknown>, names: string[]) => Object.keys(value).every((name) => names.includes(name))

/** As RemoteMappingFile reads it: `chosen` by the user, a file that sets a key that keeps its role is refused; `held` by a device, it is read without. */
export function readRemote(text: string, from: 'chosen' | 'held'): RemoteRead {
  if (!isWithinSize(text)) return { refused: { why: 'long' } }
  const unreadable: RemoteRead = { refused: { why: 'unreadable' } }
  let file: unknown
  try {
    file = JSON.parse(text)
  } catch {
    return unreadable
  }
  if (!isRecord(file) || !Number.isSafeInteger(file.format)) return unreadable
  // First: a later format may hold anything else.
  if (file.format !== remoteFormat) return { refused: { why: 'format', format: file.format as number } }
  const { overrides = [], global = [] } = file
  if (!hasOnly(file, ['format', 'profile', 'overrides', 'global', 'toSurvey']) || !Array.isArray(overrides) || !Array.isArray(global)) return unreadable
  const settings: RemoteSetting[] = []
  const leftOut: RemoteSetting[] = []
  const met = new Set<string>()
  for (const [entries, isOfScreen] of [[overrides, true], [global, false]] as const) {
    for (const entry of entries as unknown[]) {
      const names = isOfScreen ? ['context', 'gesture', 'action'] : ['gesture', 'action']
      if (!isRecord(entry) || !hasOnly(entry, ['key', ...names]) || !isKey(entry.key) || !names.every((name) => typeof entry[name] === 'string')) return unreadable
      const { context = null, key, gesture, action: named } = entry as { context?: string; key: number; gesture: string; action: string }
      const action = Object.hasOwn(renamed, named) ? renamed[named]! : named
      if (context !== null && !contexts.has(context)) return { refused: { why: 'name', name: context } }
      if (!presses.some((one) => one === gesture)) return { refused: { why: 'name', name: gesture } }
      if (!isAction(action)) return { refused: { why: 'name', name: named } }
      const setting = new RemoteSetting(context, key, gesture, action)
      const its = nameOf(setting)
      if (met.has(its)) return { refused: { why: 'twice', setting } }
      met.add(its)
      if (context === null || !usual.cell(context, key, gesture).isProtected) settings.push(setting)
      else if (from === 'held' || (key === back && gesture === 'LONG')) leftOut.push(setting)
      else return { refused: { why: 'kept', setting } }
    }
  }
  return { settings, leftOut }
}

/** The remote as it comes. */
const usual = new Remote([])
/** Android gives its keys an integer of 32 bits. */
const isKey = (value: unknown): value is number => Number.isInteger(value) && (value as number) === ((value as number) | 0)

function isAction(name: string): boolean {
  try {
    return Boolean(new Remote([new RemoteSetting(null, 0, 'SHORT', name)]))
  } catch {
    return false
  }
}

const nameOf = ({ context = null, key, gesture }: Pick<RemoteSetting, 'context' | 'key' | 'gesture'>) => JSON.stringify([context, key, gesture])
const pressOf = ({ context = null, key, gesture }: RemoteSetting): Press => ({ context, key, gesture: gesture as Pressed })

/** What was set for this very press, null when nothing was. */
export const ownAction = (settings: RemoteSetting[], press: Press): string | null => settings.find((one) => nameOf(one) === nameOf(press))?.action ?? null

/** `settings` with `action` on one press, null for what it does by itself. */
export const withAction = (settings: RemoteSetting[], press: Press, action: string | null): RemoteSetting[] => [
  ...settings.filter((one) => nameOf(one) !== nameOf(press)),
  ...(action === null ? [] : [new RemoteSetting(press.context, press.key, press.gesture, action)]),
]

/** The arrows, OK and Back: the keys that every remote has. */
const everywhere = [19, 20, 21, 22, 23, back]
/** What opens the list, the guide or the search over the picture. */
const waysToLists: ReadonlySet<string> = new Set(['CHANNEL_LIST', 'HIDE_OVERLAY_OR_CHANNEL_LIST', 'GUIDE', 'MINI_GUIDE', 'SEARCH'])

/** Whether a key that every remote has opens the list, the guide or the search from the picture. The TV asks less: it counts the keys that some remotes do not have. */
export function leadsToLists(settings: RemoteSetting[]): boolean {
  const remote = new Remote(settings)
  return everywhere.some((key) => presses.some((gesture) => waysToLists.has(remote.cell('live', key, gesture).action ?? '')))
}

/** What was set for a press, and what is instead; null for nothing. */
export type Difference = { press: Press; before: string | null; after: string | null }

/** Every press that is not set the same in both, screen by screen, in the order of the TV. */
export function differencesOf(before: RemoteSetting[], after: RemoteSetting[]): Difference[] {
  const all = new Map([...before, ...after].map((one) => [nameOf(one), pressOf(one)]))
  const [formerly, now] = [before, after].map((settings) => new Map(settings.map((one) => [nameOf(one), one.action]))) as [Map<string, string>, Map<string, string>]
  const screens = new Map([null, ...contexts].map((context, at) => [context, at]))
  const order = (one: Press, other: Press) =>
    screens.get(one.context)! - screens.get(other.context)! || one.key - other.key || presses.indexOf(one.gesture) - presses.indexOf(other.gesture)
  return [...all]
    .map(([name, press]) => ({ press, before: formerly.get(name) ?? null, after: now.get(name) ?? null }))
    .filter((one) => one.before !== one.after)
    .sort((one, other) => order(one.press, other.press))
}
