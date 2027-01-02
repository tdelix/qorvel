import { text } from '../language.ts'
import type { Overlay } from '../shared/shared.mjs'
import { readPin, type KeptPin } from './pin.ts'

/** A profile as the vault has it. `cap` is its age limit, null for none. */
export type ProfileDetail = { id: string; name: string; isChild: boolean; pin: KeptPin | null; cap: number | null }

/** Those of the household, in their order. */
export function detailsOf({ profiles, writes }: Overlay): ProfileDetail[] {
  const said = new Map(profiles.map(({ id }) => [`profile/${id}`, new Map<string, unknown>()]))
  for (const { record, field, value } of writes) said.get(record)?.set(field, value ?? null)
  return profiles.map(({ id, name }) => {
    const its = said.get(`profile/${id}`)!
    const cap = its.get('rating_cap')
    return { id, name, isChild: its.get('is_child') === 1, pin: readPin(its.get('pin_hash'), its.get('pin_salt')), cap: typeof cap === 'number' ? cap : null }
  })
}

export const detailOf = (overlay: Overlay, id: string): ProfileDetail | null => detailsOf(overlay).find((profile) => profile.id === id) ?? null

/** The first profile of a household, until someone names it: every device calls it in its own language. */
const unnamed = '@default'
export const nameOfProfile = ({ name }: { name: string }): string => (name === unnamed ? text('profile_default_name') : name)
