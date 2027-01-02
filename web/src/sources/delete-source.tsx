import { useMemo, useState } from 'preact/hooks'
import { CarefulDeletion } from '../careful-deletion.tsx'
import type { VaultSummary } from '../home/vault-summary.ts'
import { plural, text } from '../language.ts'
import { addresses } from '../navigation.ts'
import { howTold, sendChanges } from '../sync/sending.ts'
import { goingWith } from './going.ts'
import type { SourceDetail } from './source-detail.ts'
import { deleteSource } from './source-store.ts'
import { tellOn } from './told-next.tsx'

type Asked = { vault: VaultSummary; source: SourceDetail; /** Null when they cannot be counted here. */ channels: number | null }

/** Deletes a source for the whole household, once the user was told what goes with it and said to have understood. */
export function DeleteSource(asked: Asked) {
  const [isAsked, setAsked] = useState(false)
  return (
    <>
      <button type="button" class="secondary lost next" onClick={() => setAsked(true)}>
        {text('sources_delete')}
      </button>
      {isAsked && <Question {...asked} close={() => setAsked(false)} />}
    </>
  )
}

const told = { everywhere: 'site_source_deleted', later: 'site_source_deleted_later', here: 'site_source_deleted_here' } as const

function Question({ vault: { vault, overlay, isMissing }, source: { id, name, index }, channels, close }: Asked & { close(): void }) {
  const going = useMemo(() => goingWith(overlay, { source: id }, Date.now()), [overlay, id])
  const does = async () => {
    // One that another device deleted meanwhile is gone as well.
    await deleteSource(vault.identifier, id)
    void sendChanges()
    // The others hear of it once the storage does: it may be found not to while this is told.
    tellOn('sources', () => text(told[howTold()], name))
    // Going back from there does not come back to what is gone.
    location.replace(addresses.sources)
    return null
  }
  return (
    <CarefulDeletion
      title={text('sources_delete_ask', name)}
      about={text('site_source_delete_everywhere')}
      goes={text('site_source_delete_goes')}
      first={index && <li>{channels === null ? text('site_source_channels_unknown') : plural('sources_channels', channels)}</li>}
      going={going}
      rest={text('site_source_delete_rest')}
      after={[...(isMissing ? [text('site_source_delete_partial')] : []), text('site_source_delete_later'), text('site_source_delete_backup')]}
      does={does}
      close={close}
    />
  )
}
