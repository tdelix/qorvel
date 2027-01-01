import type { Change } from '../changes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { text } from '../language.ts'
import { nameOfProfile } from '../profiles/profile-detail.ts'
import { differencesOf, leadsToLists } from '../remote.ts'
import { chosenAs, valueName } from '../settings/controls.tsx'
import type { Overlay, Source } from '../shared/shared.mjs'
import type { ChangeTold } from './changes-told.tsx'
import type { DeviceSetting, DeviceSettings, Edit } from './device-settings.ts'
import { engineName, wholeLine } from './engine-choice.tsx'
import { engineLinesOf } from './engine-lines.tsx'
import { hasName, nameNow, offerOf } from './offers.ts'
import { headings, ownTitles } from './own-titles.ts'
import { pressTitle, setName } from './remote-names.ts'

// What a device would have of the settings of another, one by one, before anything of it is written.

/** What is not brought there: `unable` when the device cannot have it, `unknown` when this version cannot read it. */
export type Left = { name: string; why: 'unable' | 'unknown' }
/** What would change under one heading, and what would not though it is not the same there. `isLocking` when the remote that is brought opens no list with the keys that every one has. */
export type CopyOf = { changes: ChangeTold[]; left: Left[]; edit: Edit; isLocking?: boolean }

type Read = { settings: DeviceSettings; overlay: Overlay; delivered: Source[]; /** Whose list the channels are named by. */ profile: string; /** Whether nothing of this profile is to be seen. */ isClosed(profile: string): boolean }

/** The versions that the app is offered are apart from the other settings of the app: a device that is to try them out was chosen for that. */
const sectionOf = ({ key, heading }: DeviceSetting): string | null => (key === 'update_channel' ? 'previews' : heading)

/** The headings of a copy, in the order they are shown. */
export const copyHeadings = { ...headings, previews: 'settings_previews' } as const

/** The headings under which `device` has something that another may be given. */
export const sectionsOf = (settings: DeviceSettings, device: Identifier): Set<string> =>
  new Set([
    ...settings.settings(device).flatMap((one) => {
      const heading = sectionOf(one)
      return heading !== null && offerOf(one, null) ? [heading] : []
    }),
    ...(settings.engineChoices(device).length > 0 ? ['picture'] : []),
    ...(settings.remote(device) ? ['remote'] : []),
    ...ownSections(settings),
  ])

/** Those of the settings of a profile, which every device may keep for itself. */
const ownSections = (settings: DeviceSettings) => settings.ofProfiles().flatMap(({ key, heading }) => (heading !== null && Object.hasOwn(ownTitles, key) ? [heading] : []))

/** What `to` would have instead of what it has, by heading, for all to be there as on `from`. */
export function copyOf(read: Read, from: Identifier, to: Identifier): Map<string, CopyOf> {
  const sections = new Map<string, CopyOf>()
  const under = (heading: string) => sections.get(heading) ?? sections.set(heading, { changes: [], left: [], edit: { changes: [], undo: [] } }).get(heading)!
  const bring = (heading: string, told: ChangeTold[], edit: Edit | null, name: string) => {
    const its = under(heading)
    if (!edit) return void its.left.push({ name, why: 'unable' })
    its.changes.push(...told)
    its.edit = { changes: [...its.edit.changes, ...edit.changes], undo: [...its.edit.undo, ...edit.undo] }
  }
  const leave = (heading: string, name: string, why: Left['why']) => under(heading).left.push({ name, why })
  ofDevice(read, from, to, bring, leave)
  ofProfiles(read, from, to, bring, leave)
  ofEngines(read, from, to, bring, leave)
  ofRemote(read, from, to, bring, leave)
  const remote = sections.get('remote')
  if (remote && remote.changes.length > 0) remote.isLocking = !leadsToLists(read.settings.remote(from)!.settings!)
  return sections
}

type Bring = (heading: string, told: ChangeTold[], edit: Edit | null, name: string) => void
type Leave = (heading: string, name: string, why: Left['why']) => void

function ofDevice({ settings }: Read, from: Identifier, to: Identifier, bring: Bring, leave: Leave): void {
  const there = new Map(settings.settings(to).map((one) => [one.key, one]))
  for (const one of settings.settings(from)) {
    const offer = offerOf(one, null)
    const heading = sectionOf(one)
    if (!offer || heading === null) continue
    const its = there.get(one.key)
    const now = its && offerOf(its, null)
    if (!hasName(offer)) leave(heading, offer.title, 'unknown')
    else if (!its || !now) {
      // Nobody chose it: nothing of it is missing there.
      if (one.value !== null) leave(heading, offer.title, 'unable')
    } else if (now.current !== offer.current) {
      const told = { key: one.key, name: offer.title, before: nameNow(now), after: nameNow(offer) }
      bring(heading, [told], settings.set(to, one.key, one.value), offer.title)
    }
  }
}

function ofProfiles({ settings, overlay, isClosed }: Read, from: Identifier, to: Identifier, bring: Bring, leave: Leave): void {
  for (const { id, name } of overlay.profiles) {
    if (isClosed(id)) continue
    const there = new Map(settings.own(to, id).map((one) => [one.key, one]))
    for (const { key, heading, isOwn, value, isUnknown } of settings.own(from, id)) {
      if (heading === null || !Object.hasOwn(ownTitles, key)) continue
      const its = there.get(key)!
      if (!isOwn && !its.isOwn) continue
      const title = overlay.profiles.length > 1 ? chosenAs(nameOfProfile({ name }), text(ownTitles[key]!)) : text(ownTitles[key]!)
      if (isOwn && isUnknown) {
        leave(heading, title, 'unknown')
        continue
      }
      if (isOwn && its.isOwn && !its.isUnknown && valueName(key, its.value) === valueName(key, value)) continue
      const told = (one: { isOwn: boolean; value: typeof value; isUnknown: boolean }) =>
        `${one.isUnknown ? text('site_device_unknown') : valueName(key, one.value)} (${text(one.isOwn ? 'site_device_own' : 'site_device_shared')})`
      const change = { key: `${id} ${key}`, name: title, before: told(its), after: told({ isOwn, value, isUnknown }) }
      bring(heading, [change], isOwn ? settings.setOwn(to, id, key, value) : settings.follow(to, id, [key]), title)
    }
  }
}

function ofEngines({ settings, overlay, delivered, profile }: Read, from: Identifier, to: Identifier, bring: Bring, leave: Leave): void {
  if (settings.engineChoices(from).length === 0) return
  const title = text('site_engine_by_channel')
  const chosen = [...new Set([from, to].flatMap((device) => settings.engines(device).map(({ channel }) => channel)))]
  if (chosen.length === 0) return
  const choices = settings.engineChoices(to)
  if (choices.length === 0) {
    leave('picture', title, 'unable')
    return
  }
  const { lines, unnamed } = engineLinesOf(overlay, profile, delivered, chosen)
  // Nobody could be told which they are.
  const isSame = (channel: string) => {
    const [one, its] = [settings.engineOf(from, [channel]), settings.engineOf(to, [channel])]
    return !one.isUnknown && !its.isUnknown && one.value === its.value
  }
  if (!unnamed.every(isSame)) leave('picture', text('site_copy_engines_unnamed'), 'unknown')
  const asked = new Map<string, string | null>()
  const changes: ChangeTold[] = []
  for (const line of lines) {
    const [one, its] = [from, to].map((device) => settings.engineOf(device, wholeLine(line))) as [ReturnType<DeviceSettings['engineOf']>, ReturnType<DeviceSettings['engineOf']>]
    const name = `${title} · ${line.name}`
    if (one.isUnknown) leave('picture', name, 'unknown')
    else if (one.value !== its.value || its.isUnknown) {
      if (one.value !== null && !choices.includes(one.value)) {
        leave('picture', name, 'unable')
        continue
      }
      for (const id of wholeLine(line)) asked.set(id, one.value)
      changes.push({ key: line.id, name, before: its.isUnknown ? text('site_device_unknown') : engineName(its.value), after: engineName(one.value) })
    }
  }
  if (asked.size > 0) bring('picture', changes, settings.setEngines(to, asked), title)
}

function ofRemote({ settings }: Read, from: Identifier, to: Identifier, bring: Bring, leave: Leave): void {
  const [one, its] = [settings.remote(from), settings.remote(to)]
  const title = text('settings_remote_title')
  if (!one) return
  if (!one.settings || (its && !its.settings)) return leave('remote', title, 'unknown')
  if (!its) {
    if (one.settings.length > 0) leave('remote', title, 'unable')
    return
  }
  const [before, after] = [its.settings!, one.settings]
  const changes = differencesOf(before, after).map((its) => ({
    key: pressTitle(its.press),
    name: pressTitle(its.press),
    before: setName(before, its.press, its.before),
    after: setName(after, its.press, its.after),
  }))
  if (changes.length > 0) bring('remote', changes, settings.setRemote(to, before, after), title)
}

/** Everything that is to be written on `devices` for what is ticked, and what of it was shown. */
export type Plan = { device: Identifier; sections: [heading: string, CopyOf][] }[]

export const planOf = (read: Read, from: Identifier, devices: Identifier[], isTicked: (heading: string) => boolean): Plan =>
  devices.map((device) => ({ device, sections: [...copyOf(read, from, device)].filter(([heading]) => isTicked(heading)) }))

export const countOf = (plan: Plan): number => plan.flatMap(({ sections }) => sections).reduce((sum, [, { changes }]) => sum + changes.length, 0)

/** All of the plan at once, null unless `drawn`, which was read by whoever asks for it, is what would be done now: whatever changed since, there or here, was not agreed to. */
export function editOf(now: Plan, drawn: Plan): Edit | null {
  if (JSON.stringify(now) !== JSON.stringify(drawn)) return null
  const edits = now.flatMap(({ sections }) => sections.map(([, { edit }]) => edit))
  const all = (of: (edit: Edit) => Change[]) => edits.flatMap(of)
  return edits.some(({ changes }) => changes.length > 0) ? { changes: all(({ changes }) => changes), undo: all(({ undo }) => undo) } : null
}
