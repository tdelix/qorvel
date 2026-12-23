import { useEffect, useRef, useState } from 'preact/hooks'
import { openOwnDevice } from '../device-store.ts'
import { ofOneKeyring } from '../home/vault-summary.ts'
import { ClosedVault, WithVault } from '../home/vault.tsx'
import { readAll } from '../journal-store.ts'
import { text } from '../language.ts'
import type { Overlay } from '../shared/shared.mjs'
import { attachments, sending } from '../sync/sending.ts'
import { StorageUnreachable } from '../sync/storage.ts'
import type { VaultStorage } from '../sync/vault-storage.ts'
import { SourceIndexes, type ReadSources } from './effective-list.ts'
import { indexesOnDisk } from './kept-indexes.ts'
import { ListScreen } from './list-screen.tsx'

type Listed = { overlay: Overlay; read: ReadSources; isMissing: boolean }
type AttachmentsOf = Pick<VaultStorage, 'attachment'> & Partial<Pick<VaultStorage, 'vault'>>

/** The list of the vault that this browser is of: what it has of it at once, with or without the network, then what was published since. */
export const VaultList = () => <WithVault>{() => <ReadList />}</WithVault>

function ReadList() {
  const [listed, setListed] = useState<Listed | 'closed' | null>(null)
  const indexes = useRef<SourceIndexes>(null)
  indexes.current ??= new SourceIndexes(indexesOnDisk)
  /** One reading at a time: two would ask for the same indexes. */
  const reading = useRef(Promise.resolve())
  const { ended } = sending.value
  useEffect(() => {
    let isLeft = false
    const show = (read: Listed) => {
      if (!isLeft) setListed(read)
    }
    reading.current = reading.current.then(() => (isLeft ? undefined : readList(indexes.current!, show))).catch(() => {
      if (!isLeft) setListed((shown) => shown ?? 'closed')
    })
    return () => {
      isLeft = true
    }
  }, [ended])
  if (listed === 'closed') return <ClosedVault />
  return listed ? <ListScreen {...listed} /> : <p class="hint">{text('site_list_receiving')}</p>
}

const away: AttachmentsOf = { attachment: () => Promise.reject(new StorageUnreachable()) }

async function readList(indexes: SourceIndexes, show: (read: Listed) => void): Promise<void> {
  const here = await ofOneKeyring(() => readWith(indexes, away))
  const storage = attachments()
  const isWhole = !here?.read.failure
  // A source that is about to be asked for is not said to have been refused.
  if (here && (isWhole || !storage || here.read.delivered.length > 0)) show(storage ? { ...here, read: { ...here.read, sources: here.read.sources.filter(({ state }) => state !== 'unanswered') } } : here)
  if (isWhole || !storage) return
  const read = await ofOneKeyring(() => readWith(indexes, storage))
  if (read) show(read)
}

/** Null when this browser is of no vault any more. */
async function readWith(indexes: SourceIndexes, storage: AttachmentsOf): Promise<Listed | null> {
  const own = await openOwnDevice()
  if (!own) return null
  try {
    const { state, shared } = await readAll(own.keyring)
    // The storage may be that of a vault that was left since.
    const asked = storage.vault === own.keyring.vault ? storage : away
    return { overlay: shared, read: await indexes.refresh(shared, own.keyring, asked), isMissing: state.laterKey !== null }
  } finally {
    own.keyring.close()
  }
}
