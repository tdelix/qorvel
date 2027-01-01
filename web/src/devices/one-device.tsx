import type { ComponentChildren } from 'preact'
import { useMemo } from 'preact/hooks'
import { text } from '../language.ts'
import { useLast } from '../list/told.tsx'
import { WithList, type Listed, type MakeOn, type OtherDevice } from '../list/vault-list.tsx'
import { addresses, deviceShown } from '../navigation.ts'
import { isOpened, WaitsForPin } from '../profiles/lock.ts'
import type { Gestures, Overlay } from '../shared/shared.mjs'
import { DeviceSettings, type Edit, type Standing } from './device-settings.ts'

// What the pages of one device have in common.

export type OneDevice = Listed & { makeOn: MakeOn; device: OtherDevice }

/** What `children` makes of the device that the address says, as long as it is there. */
export const WithDevice = ({ children }: { children(its: OneDevice): ComponentChildren }) => (
  <WithList>
    {(listed, makeOn) => {
      const device = listed.devices.find(({ identifier }) => identifier === deviceShown.value)
      return device ? children({ ...listed, makeOn, device }) : <Gone />
    }}
  </WithList>
)

const Gone = () => (
  <>
    <p class="hint">{text('site_device_gone')}</p>
    <a class="secondary" href={addresses.devices}>
      {text('site_devices')}
    </a>
  </>
)

const standings = { waiting: 'site_device_is_waiting', applied: 'site_device_applied', refused: 'site_device_refused' } as const
export const standingOf = (standing: Standing): string | null => (standing === 'settled' ? null : text(standings[standing]))

/** What was just asked of a device, which does it once it is on. */
export const askedOf = (device: OtherDevice, words: () => string) => () => text('site_device_asked', words(), device.name)

type Edits = { overlay: Overlay; makeOn: MakeOn; /** The profile that this browser shows. */ opened: string; /** The one whose settings are changed. */ profile: string; /** What is told when there is no doing it any more. */ changed?: 'site_device_changed' | 'site_copy_changed' }

/** The settings of the devices as they are drawn, and the way to change them as they are when that is done: `edit` gives null when there is no doing it any more. */
export function useEdits({ overlay, makeOn, opened, profile, changed = 'site_device_changed' }: Edits) {
  const settings = useMemo(() => new DeviceSettings(overlay, opened, isOpened.value), [overlay, opened, isOpened.value])
  const { told, tell, takeBack, forget } = useLast()
  /** Whether it was done. */
  const make = async (words: () => string, edit: (now: DeviceSettings, gestures: Gestures, state: Overlay) => Edit | null): Promise<boolean> => {
    let isMade = false
    await tell(async () => {
      const undo = await makeOn(profile, (gestures, state) => {
        const now = new DeviceSettings(state, opened, isOpened.value)
        if (now.isHeld) throw new WaitsForPin()
        return edit(now, gestures, state)
      })
      isMade = undo !== null
      return undo ? { words, undo, whyNotUndone: () => text('site_device_not_undone') } : { words: () => text(changed), undo: null }
    })
    return isMade
  }
  return { settings, make, told, takeBack, forget }
}
