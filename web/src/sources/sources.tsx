import { Unsent } from '../home/unsent.tsx'
import { WithVault } from '../home/vault.tsx'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'

export const WaitingSource = ({ name }: { name: string }) => (
  <div class="card">
    <b class="name">{text('site_source_waiting', name)}</b>
    <small>{text('site_source_waiting_how')}</small>
  </div>
)

export const Sources = () => (
  <WithVault>
    {({ sources, unsent }) => (
      <>
        <Unsent count={unsent} />
        {sources.length === 0 && <p class="hint">{text('site_sources_none')}</p>}
        {sources.map(({ id, name, isWaiting }) =>
          isWaiting ? (
            <WaitingSource key={id} name={name} />
          ) : (
            <div key={id} class="card">
              <b class="name">{name}</b>
              <small>{text('site_source_published')}</small>
            </div>
          ),
        )}
        <a class="secondary" href={addresses.addSource}>
          {text('source_title')}
        </a>
      </>
    )}
  </WithVault>
)
