import { useEffect, useState } from 'preact/hooks'
import { openOwnDevice } from '../device-store.ts'
import { onLeft } from '../leaving.ts'
import { SourceIndexes } from '../list/effective-list.ts'
import { indexesOnDisk } from '../list/kept-indexes.ts'
import type { Overlay } from '../shared/shared.mjs'
import { attachments, sending } from '../sync/sending.ts'
import { StorageUnreachable } from '../sync/storage.ts'

/** How many channels each source delivers, by its identifier, as a TV published them last. One whose list cannot be read, or not yet, is not there. */
export type ChannelCounts = ReadonlyMap<string, number>

/** What was counted last, by source, with the digest of the list that it is of: a list takes long to open. */
let counted = new Map<string, { digest: string; count: number }>()
onLeft(() => (counted = new Map()))

const countsOf = ({ sources }: Overlay): ChannelCounts =>
  new Map(sources.flatMap(({ id, index }) => (index && counted.get(id)?.digest === index.digest ? [[id, counted.get(id)!.count] as const] : [])))
const isAllCounted = (overlay: Overlay) => overlay.sources.every(({ id, index }) => !index || counted.get(id)?.digest === index.digest)

/** Those of `overlay`: what this browser has of them, then what its storage gives. Null until the first of the two is done. */
export function useChannelCounts(overlay: Overlay): ChannelCounts | null {
  const [counts, setCounts] = useState<ChannelCounts | null>(() => (isAllCounted(overlay) ? countsOf(overlay) : null))
  const { isOpen, ended } = sending.value
  const lists = overlay.sources.map(({ id, index }) => `${id} ${index?.digest ?? ''}`).join()
  useEffect(() => {
    let isLeft = false
    const tell = () => isLeft || setCounts(countsOf(overlay))
    void (async () => {
      const storage = attachments()
      for (const asked of [away, ...(storage ? [storage] : [])]) {
        if (!isLeft && !isAllCounted(overlay)) await count(overlay, asked)
        tell()
      }
    })().catch(tell)
    return () => {
      isLeft = true
    }
  }, [lists, isOpen, ended])
  return counts
}

const away: Pick<NonNullable<ReturnType<typeof attachments>>, 'attachment'> & { vault?: string } = { attachment: () => Promise.reject(new StorageUnreachable()) }

async function count(overlay: Overlay, asked: typeof away): Promise<void> {
  const own = await openOwnDevice()
  if (!own) return
  try {
    // The storage may be that of a vault that was left since.
    const storage = asked.vault === own.keyring.vault ? asked : away
    const { sources, delivered } = await new SourceIndexes(indexesOnDisk).refresh(overlay, own.keyring, storage)
    for (const { id, index } of overlay.sources) {
      const its = delivered.find((source) => source.id === id)
      // One that is behind what was published last would have another count.
      if (its && index && sources.find((source) => source.id === id)?.state === 'ready') counted.set(id, { digest: index.digest, count: its.channels.length })
    }
  } finally {
    own.keyring.close()
  }
}
