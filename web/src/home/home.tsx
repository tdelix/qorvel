import { useEffect, useState } from 'preact/hooks'
import { TakeOut } from '../devices/take-out.tsx'
import { Chevron, VaultRing } from '../icons.tsx'
import { moment, plural, text } from '../language.ts'
import { readNews } from '../list/news.ts'
import { profileToOpen } from '../list/profile-choice.ts'
import { addresses } from '../navigation.ts'
import { isShut } from '../profiles/lock.ts'
import type { Overlay } from '../shared/shared.mjs'
import { WaitingSource } from '../sources/sources.tsx'
import { Unsent } from './unsent.tsx'
import type { KnownSource } from './vault-summary.ts'
import { WithVault } from './vault.tsx'

/** How the vault is, then what asks for something to be done: a device that may be lost, a source that no TV read yet. */
export const Home = () => (
  <WithVault>
    {({ vault, devices, sources, readAt, quiet, unsent, overlay, size }) => {
      const waiting = sources.filter(({ isWaiting }) => isWaiting)
      return (
        <>
          <div class="vault-line">
            <VaultRing />
            <p>
              <b>{text('site_vault_open')}</b>
              <small>{`${plural('site_vault_devices', devices)} · ${plural('site_vault_sources', sources.length)}`}</small>
              <small>{readAt === null ? text('site_vault_never_synced') : text('site_vault_synced', moment(new Date(readAt), new Date()))}</small>
            </p>
          </div>
          <Unsent count={unsent} />
          {size && <p class="card">{text(size === 'tooLarge' ? 'vault_state_too_large' : 'vault_state_nearly_too_large')}</p>}
          {quiet.length + waiting.length > 0 && <h2>{text('site_home_look')}</h2>}
          {quiet.map(({ identifier, name, days }) => (
            <div key={identifier} class="card">
              <b class="name">{plural('site_device_quiet', days, name)}</b>
              <small>{text('site_device_quiet_about')}</small>
              <TakeOut vault={vault} device={identifier} />
            </div>
          ))}
          {waiting.map((source) => (
            <WaitingSource key={source.id} name={source.name} />
          ))}
          <Lists sources={sources} overlay={overlay} />
        </>
      )
    }}
  </WithVault>
)

/** When the channels of each source changed last, which is not when they were looked at last, and a way to what came and went since the profile that is open was told. */
function Lists({ sources, overlay }: { sources: KnownSource[]; overlay: Overlay }) {
  const opened = profileToOpen(overlay.profiles)?.id ?? ''
  // What came and went is of a list that its PIN keeps.
  const profile = isShut(overlay, opened) ? '' : opened
  const listed = sources.flatMap(({ id, name, list }) => (list ? [{ id, name, ...list }] : []))
  const [isNew, setNew] = useState<ReadonlySet<string>>(new Set())
  useEffect(() => {
    let isLeft = false
    readNews(overlay, profile).then(
      (found) => isLeft || setNew(new Set(found.map(({ id }) => id))),
      () => {},
    )
    return () => {
      isLeft = true
    }
  }, [listed.map(({ id, digest }) => `${id} ${digest}`).join(), profile])
  if (listed.length === 0) return null
  return (
    <>
      <h2>{text('site_lists')}</h2>
      {listed.map(({ id, name, madeAt }) => {
        const told = (
          <span>
            <b class="name">{name}</b>
            <small>{text('site_list_changed_at', moment(new Date(madeAt), new Date()))}</small>
            {isNew.has(id) && <strong>{text('site_news_see')}</strong>}
          </span>
        )
        return isNew.has(id) ? (
          <a key={id} class="row" href={addresses.news}>
            {told}
            <Chevron />
          </a>
        ) : (
          <div key={id} class="row">
            {told}
          </div>
        )
      })}
    </>
  )
}
