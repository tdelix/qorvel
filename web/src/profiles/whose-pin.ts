import type { Overlay } from '../shared/shared.mjs'
import { detailsOf, type ProfileDetail } from './profile-detail.ts'

/** What is done with a profile that the PIN of one may be asked for: a PIN, its first or a new one, none any more, another age limit, or its deletion. */
export type Guarded = 'pin' | 'noPin' | 'cap' | 'deletion'

/**
 * The profiles of which one PIN is asked for before `what` is done with profile `id`, itself first when it has one, whatever PIN opened the visit; null when that one is enough. As in
 * the app (`ProfileStore`), a profile goes, or loses its PIN, with this PIN alone, and the limit of the only adult asks for its own. It is given another PIN with that of any adult too: an
 * adult who has none does that for a child alone, for the PIN of an adult closes a profile, and a new one opens it. Nor does such an adult make a first one without that of an adult who has
 * one: it would then be worth that of another adult.
 */
export function whosePin(state: Overlay, id: string, what: Guarded): ProfileDetail[] | null {
  const profiles = detailsOf(state)
  const its = profiles.find((profile) => profile.id === id)
  if (!its) return null
  const adults = profiles.filter((profile) => profile.id !== id && !profile.isChild)
  const closed = adults.filter(({ pin }) => pin)
  if (!its.pin) return what === 'pin' && !its.isChild && closed.length > 0 ? closed : null
  if (what === 'deletion' || what === 'noPin') return [its]
  if (what === 'cap') return its.cap !== null && adults.length === 0 ? [its] : null
  if (its.isChild && closed.length < adults.length) return null
  return [its, ...closed]
}
