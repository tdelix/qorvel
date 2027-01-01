import type { Identifier } from '../crypto/identifier.ts'
import { text } from '../language.ts'
import { unquoted } from '../pair/shown-name.ts'
import type { Refused } from '../refused-store.ts'
import type { Places } from '../sync/places.ts'

/** What is to be done of `device`, which has its place, once the storage refuses it, or may; null when nothing is. */
export const accessOf = (device: Identifier, { sure, maybe }: Refused): string | null => (sure.has(device) ? text('vault_device_cut') : maybe.has(device) ? text('vault_device_maybe_cut') : null)

/** The same of all those of `places` that keep their place, but for `without`, for whoever has just agreed. */
export function accessOfKept({ devices, refused }: Pick<Places, 'devices' | 'refused'>, without: ReadonlySet<Identifier>): string[] {
  const namesOf = (names: ReadonlySet<Identifier>) =>
    devices
      .filter(({ identifier }) => names.has(identifier) && !without.has(identifier))
      .map(({ name }) => unquoted(name))
      .join(', ')
  const [sure, maybe] = [namesOf(refused.sure), namesOf(refused.maybe)]
  return [...(sure ? [text('vault_devices_cut', sure)] : []), ...(maybe ? [text('vault_devices_maybe_cut_after', maybe)] : [])]
}
