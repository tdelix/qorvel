import { useMemo } from 'preact/hooks'
import { Chevron } from '../icons.tsx'
import { plural, text } from '../language.ts'
import { WithList, type Listed, type OtherDevice } from '../list/vault-list.tsx'
import { addresses } from '../navigation.ts'
import { DeviceSettings } from './device-settings.ts'

/** The other devices of the vault, to set one from here. */
export const Devices = () => <WithList>{(listed) => <DeviceList {...listed} />}</WithList>

/** What the keyring says of a browser. */
export const isBrowser = ({ platform }: OtherDevice): boolean => platform === 'web'

function DeviceList({ overlay, devices, isMissing }: Listed) {
  // Nothing is changed from this screen: whoever is of the profile that is open does not matter.
  const settings = useMemo(() => new DeviceSettings(overlay, ''), [overlay])
  const about = (device: OtherDevice): string => {
    const card = settings.card(device.identifier)
    if (card) return card.model ?? ''
    return text(isBrowser(device) ? 'site_device_browser' : 'site_device_old')
  }
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      {devices.map((device) => {
        const waiting = settings.waiting(device.identifier)
        return (
          <a key={device.identifier} class="row device" href={addresses.device + device.identifier}>
            <span>
              <b>{device.name}</b>
              <small>{about(device)}</small>
              {waiting > 0 && <small class="standing">{plural('site_device_waiting', waiting)}</small>}
            </span>
            <Chevron />
          </a>
        )
      })}
      <p class="hint">{text(devices.length === 0 ? 'site_devices_none' : 'site_devices_here')}</p>
    </>
  )
}
