import { useEffect, useMemo, useRef, useState } from 'preact/hooks'
import type { Identifier } from '../crypto/identifier.ts'
import { Unsent } from '../home/unsent.tsx'
import { Chevron } from '../icons.tsx'
import { plural, text } from '../language.ts'
import { WithList, type Listed } from '../list/vault-list.tsx'
import { addresses } from '../navigation.ts'
import { allowedIfMissing } from '../profiles/lock.ts'
import { newsOf } from '../sync/last-news.ts'
import { keepGuests, type TakenOut } from '../removal-store.ts'
import { DeviceSettings } from './device-settings.ts'
import { lastChange } from './last-change.ts'
import { accessOf } from './refused.ts'
import { addedBy, isBrowser, letInBy, type Member, type Vault } from './members.ts'
import { TakeOut, useRemovals } from './take-out.tsx'

/** The devices of the vault, to set one from here or to take it out. */
export const Devices = () => <WithList>{(listed) => <DeviceList {...listed} />}</WithList>

function DeviceList({ overlay, vault, isMissing, lastNews }: Listed) {
  // Nothing is changed from this screen: whoever is of the profile that is open does not matter.
  const settings = useMemo(() => new DeviceSettings(overlay, ''), [overlay])
  const news = useMemo(() => newsOf(lastNews, overlay), [lastNews, overlay])
  const { leaving, takenOut, refused } = useRemovals(vault)
  const gone = useGone(vault, leaving)
  const about = (device: Member): string => {
    const card = settings.card(device.identifier)
    if (card) return [card.model, card.appVersion && `${text('settings_version')} ${card.appVersion}`].filter(Boolean).join(' · ')
    return text(isBrowser(device) ? 'site_device_browser' : 'site_device_old')
  }
  const active = vault.members.filter(({ isOut }) => !isOut)
  const others = active.filter(({ identifier }) => identifier !== vault.here)
  return (
    <>
      <div role="status">
        {isMissing && <p class="card">{text('vault_missing')}</p>}
        {gone.map(({ identifier, name }) => (
          <p key={identifier} class="card">
            {text('vault_devices_removed', name)}
          </p>
        ))}
      </div>
      <Unsent count={leaving.size} />
      <Guests vault={vault} takenOut={takenOut} leaving={leaving} />
      {others.map((device) => {
        const waiting = settings.waiting(device.identifier)
        return (
          <a key={device.identifier} class="row device" href={addresses.device + device.identifier}>
            <span>
              <b>{device.name}</b>
              <Small>{about(device)}</Small>
              <Small>{lastChange(device.identifier, news)}</Small>
              <Small>{addedBy(device, vault)}</Small>
              {waiting > 0 && <small class="standing">{plural('site_device_waiting', waiting)}</small>}
              {leaving.has(device.identifier) && <small class="standing">{text('vault_devices_leaving')}</small>}
              {!leaving.has(device.identifier) && <Small>{accessOf(device.identifier, refused)}</Small>}
            </span>
            <Chevron />
          </a>
        )
      })}
      {active
        .filter(({ identifier }) => identifier === vault.here)
        .map((device) => (
          <div key={device.identifier} class="row device">
            <span>
              <b>{device.name}</b>
              <small>{text('vault_devices_this')}</small>
              <Small>{addedBy(device, vault)}</Small>
            </span>
          </div>
        ))}
      {others.some(({ identifier }) => lastChange(identifier, news)) && <p class="hint">{text('site_device_last_change_about')}</p>}
      <p class="hint">{text(others.length === 0 ? 'vault_devices_alone' : 'vault_devices_not_this')}</p>
      {vault.members
        .filter(({ isOut }) => isOut)
        .map((device) => (
          <div key={device.identifier} class="row device">
            <span>
              <b>{device.name}</b>
              <small>{text('vault_devices_out')}</small>
              <Small>{addedBy(device, vault)}</Small>
            </span>
          </div>
        ))}
    </>
  )
}

const Small = ({ children }: { children: string | null }) => (children ? <small>{children}</small> : null)

/** Those that lost their place while this is shown, of the ones that were to. */
function useGone({ members }: Vault, leaving: ReadonlySet<Identifier>): Member[] {
  const awaited = useRef(new Set<Identifier>())
  const [gone, setGone] = useState<ReadonlySet<Identifier>>(new Set())
  useEffect(() => {
    for (const device of leaving) awaited.current.add(device)
    const left = members.filter(({ identifier, isOut }) => isOut && awaited.current.delete(identifier)).map(({ identifier }) => identifier)
    if (left.length > 0) setGone((former) => new Set([...former, ...left]))
  })
  return members.filter(({ identifier }) => gone.has(identifier))
}

/** Those that came in by a device that was taken out from here, for the user to keep them or to take them out as well: asked until it is answered, whenever that is. */
function Guests({ vault, takenOut, leaving }: { vault: Vault; takenOut: TakenOut; leaving: ReadonlySet<Identifier> }) {
  const shown = new Set<Identifier>()
  const questions = vault.members
    // One that has its place again was put back since.
    .filter(({ identifier, isOut }) => takenOut.has(identifier) && (isOut || leaving.has(identifier)))
    .map((from) => ({ from, guests: letInBy(from.identifier, vault).filter(({ identifier }) => !leaving.has(identifier) && !takenOut.get(from.identifier)!.has(identifier)) }))
  /** What is said of those that are shown together, `kept`, is said of them alone, whichever let them in. */
  const keep = async (kept: Member[]) => {
    try {
      if (!(await allowedIfMissing())) return
      await keepGuests(new Map(questions.map(({ from, guests }) => [from.identifier, new Set(guests.filter((guest) => kept.includes(guest)).map(({ identifier }) => identifier))])))
      document.querySelector('h1')?.focus()
    } catch (error) {
      console.warn('What was said of the devices was not kept', error)
    }
  }
  return (
    <>
      {questions.map(({ from, guests: all }) => {
        const guests = all.filter(({ identifier }) => !shown.has(identifier))
        for (const { identifier } of guests) shown.add(identifier)
        if (guests.length === 0) return null
        return (
          <section key={from.identifier} class="card" aria-labelledby={`guests-${from.identifier}`}>
            <p id={`guests-${from.identifier}`} class="name">
              {text('vault_devices_let_in', from.name)}
            </p>
            <ul class="guests">
              {guests.map((device) => (
                <li key={device.identifier}>
                  <b class="name">{device.name}</b>
                  <Small>{addedBy(device, vault)}</Small>
                  <TakeOut vault={vault} device={device.identifier} />
                </li>
              ))}
            </ul>
            <button type="button" class="secondary" onClick={() => void keep(guests)}>
              {text('vault_backup_former_keep')}
            </button>
          </section>
        )
      })}
    </>
  )
}
