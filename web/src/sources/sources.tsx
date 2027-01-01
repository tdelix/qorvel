import { Unsent } from '../home/unsent.tsx'
import type { VaultSummary } from '../home/vault-summary.ts'
import { WithVault } from '../home/vault.tsx'
import { Chevron } from '../icons.tsx'
import { moment, plural, text } from '../language.ts'
import { addresses, sourceAddress } from '../navigation.ts'
import { useChannelCounts } from './channel-counts.ts'
import { detailsOf } from './source-detail.ts'
import { typeName } from './source-words.ts'
import { ToldHere } from './told-next.tsx'

export const WaitingSource = ({ name }: { name: string }) => (
  <div class="card">
    <b class="name">{text('site_source_waiting', name)}</b>
    <small>{text('site_source_waiting_how')}</small>
  </div>
)

export const Sources = () => (
  <>
    <WithVault>{(vault) => <All {...vault} />}</WithVault>
    <ToldHere to="sources" />
  </>
)

function All({ overlay, unsent }: VaultSummary) {
  const counts = useChannelCounts(overlay)
  const sources = detailsOf(overlay)
  return (
    <>
      <Unsent count={unsent} />
      {sources.length === 0 && <p class="hint">{text('site_sources_none')}</p>}
      {sources.map((source) => {
        const { id, name, index } = source
        const channels = counts?.get(id)
        const about = [typeName(source), channels === undefined ? null : plural('sources_channels', channels)].filter((one) => one !== null).join(' · ')
        return (
          <a key={id} class="row source" href={sourceAddress(id)}>
            <span>
              <b>{index ? name : text('site_source_waiting', name)}</b>
              {about && <small>{about}</small>}
              <small>{index ? text('site_list_changed_at', moment(new Date(index.madeAt), new Date())) : text('site_source_waiting_how')}</small>
            </span>
            <Chevron />
          </a>
        )
      })}
      <a class="secondary next" href={addresses.addSource}>
        {text('source_title')}
      </a>
    </>
  )
}
