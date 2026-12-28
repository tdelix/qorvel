import type { Identifier } from '../crypto/identifier.ts'
import { SettingValue, type Gestures } from '../shared/shared.mjs'
import type { DeviceSettings, Edit } from './device-settings.ts'
import type { SettingValue as Value } from './own-values.ts'

/** A profile as it is on one device, for whoever reads what the devices have now. */
export type Here = { settings: DeviceSettings; device: Identifier; profile: string }

const both = (edits: Edit[]): Edit => ({ changes: edits.flatMap(({ changes }) => changes), undo: edits.flatMap(({ undo }) => undo) })

/**
 * Chooses `values` for the profile as someone in front of the device would: the device alone has those of the settings that it keeps for itself, all the devices of the profile
 * have the others. All of them, or none: null when one is not to be had, or when nothing would change.
 */
export function chooseOn({ settings, device, profile }: Here, values: Record<string, Value>, gestures: Pick<Gestures, 'choose'>): Edit | null {
  if (settings.isOfChild) return null
  const here = new Map(settings.own(device, profile).map((one) => [one.key, one]))
  const edits: Edit[] = []
  const shared: SettingValue[] = []
  for (const [key, value] of Object.entries(values)) {
    const now = here.get(key)
    if (!now) return null
    if (now.value === value && !now.isUnknown) continue
    if (!now.isOwn) shared.push(new SettingValue(key, value))
    else {
      const edit = settings.setOwn(device, profile, key, value)
      if (!edit) return null
      edits.push(edit)
    }
  }
  if (shared.length > 0) {
    const edit = gestures.choose(shared)
    if (!edit) return null
    edits.push(edit)
  }
  return edits.length > 0 ? both(edits) : null
}

