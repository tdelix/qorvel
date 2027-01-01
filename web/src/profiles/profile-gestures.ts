import type { Change } from '../changes.ts'
import type { Gesture } from '../list/gesture.ts'
import type { Overlay } from '../shared/shared.mjs'
import { encoded } from '../sources/going.ts'
import type { KeptPin } from './pin.ts'
import { detailOf, detailsOf, type ProfileDetail } from './profile-detail.ts'

/**
 * Why nothing is written: the profile is `gone`, or what is to be changed of it is not what it was when it was `shown`; it is the `last` one of an adult; or its PIN is needed, by an age limit
 * (`capped`, or `noPin` when it is that limit which has none) or since it is one of a child.
 */
export type Refusal = 'gone' | 'changed' | 'last' | 'capped' | 'noPin' | 'ofChild'

const changesOf = (id: string, fields: Record<string, string | number | null>): Change[] => Object.entries(fields).map(([field, value]) => ({ record: `profile/${id}`, field, value }))
const ofPin = (pin: KeptPin | null) => ({ pin_hash: pin?.hash ?? null, pin_salt: pin?.salt ?? null })

/** A new profile, with every field of it, as the app writes one. */
export function created({ writes }: Overlay, id: string, { name, isChild, pin }: { name: string; isChild: boolean; pin: KeptPin | null }): Change[] {
  const dates = new Set(writes.filter(({ record, field }) => field === 'created_at' && record.startsWith('profile/')).map(({ value }) => value))
  // Their dates give the profiles their order, the same on every device: no two have one.
  let createdAt = Date.now()
  while (dates.has(createdAt)) createdAt++
  const unset = { rating_cap: null, ui_language: null, audio_languages: null, subtitle_languages: null, accent: null, background: null }
  return changesOf(id, { name, is_child: isChild ? 1 : 0, ...ofPin(pin), ...unset, created_at: createdAt })
}

/** One thing of a profile alone, and never over what another device made of it meanwhile. */
const edited = <Name extends 'name' | 'pin' | 'cap'>(state: Overlay, shown: ProfileDetail, of: Name, fieldsOf: (value: ProfileDetail[Name]) => Record<string, string | number | null>, value: ProfileDetail[Name], refuse?: (now: ProfileDetail) => Refusal | null): Gesture | Refusal => {
  const now = detailOf(state, shown.id)
  if (!now) return 'gone'
  if (JSON.stringify(now[of]) !== JSON.stringify(shown[of])) return 'changed'
  return refuse?.(now) ?? { changes: changesOf(shown.id, fieldsOf(value)), undo: changesOf(shown.id, fieldsOf(shown[of])) }
}

export const renamed = (state: Overlay, shown: ProfileDetail, name: string) => edited(state, shown, 'name', (name) => ({ name }), name)

/** Gives it `pin`, or takes the one it has away. */
export const withPin = (state: Overlay, shown: ProfileDetail, pin: KeptPin | null) =>
  edited(state, shown, 'pin', ofPin, pin, ({ isChild, cap }) => (pin !== null ? null : isChild ? 'ofChild' : cap !== null ? 'capped' : null))

export const withCap = (state: Overlay, shown: ProfileDetail, cap: number | null) => edited(state, shown, 'cap', (cap) => ({ rating_cap: cap }), cap, ({ pin }) => (cap !== null && !pin ? 'noPin' : null))

/** Whether it is the only one of an adult: the household keeps it. */
export function isLastAdult(overlay: Overlay, id: string): boolean {
  const adults = detailsOf(overlay).filter(({ isChild }) => !isChild)
  return adults.length === 1 && adults[0]!.id === id
}

/** Deletes it for the whole household: every device refuses what is said of it from then on, and nothing brings it back. */
export const deleted = (state: Overlay, id: string): Change[] | Refusal =>
  !detailOf(state, id) ? 'gone' : isLastAdult(state, id) ? 'last' : [{ record: 'deleted_profiles', element: encoded(id), isIn: true }]
