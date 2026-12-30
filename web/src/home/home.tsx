import { TakeOut } from '../devices/take-out.tsx'
import { VaultRing } from '../icons.tsx'
import { moment, plural, text } from '../language.ts'
import { WaitingSource } from '../sources/sources.tsx'
import { Unsent } from './unsent.tsx'
import { WithVault } from './vault.tsx'

/** How the vault is, then what asks for something to be done: a device that may be lost, a source that no TV read yet. */
export const Home = () => (
  <WithVault>
    {({ vault, devices, sources, readAt, quiet, unsent }) => {
      const waiting = sources.filter(({ isWaiting }) => isWaiting)
      return (
        <>
          <div class="hero">
            <VaultRing />
            <h2>{text('site_vault_open')}</h2>
            <p class="vault-facts">
              <span>{`${plural('site_vault_devices', devices)} · ${plural('site_vault_sources', sources.length)}`}</span>
              <span>{readAt === null ? text('site_vault_never_synced') : text('site_vault_synced', moment(new Date(readAt), new Date()))}</span>
            </p>
          </div>
          <Unsent count={unsent} />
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
        </>
      )
    }}
  </WithVault>
)
