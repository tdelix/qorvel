import type { Identifier } from './crypto/identifier.ts'
import { parseIdentifier } from './crypto/identifier.ts'
import { done, inTransaction, type Stores } from './database.ts'
import { vaultHere } from './device-store.ts'
import type { Overlay } from './shared/shared.mjs'
import { mayPass } from './sync/ask-until.ts'
import type { VaultStorage } from './sync/vault-storage.ts'

const noteName = 'unneededFiles'

/** What a deletion made here leaves at the storage of `vault`: the files that no source names any more. */
type Note = { vault: Identifier; files: Identifier[] }

/** The files that `before` names of its sources, and that nothing of `after` does. */
export function filesLeftOut(before: Overlay, after: Overlay): Identifier[] {
  const named = ({ writes }: Overlay) => new Set(writes.flatMap(({ record, field, value }) => (field === 'attachment_id' && /^source_(file|index)\//.test(record) && typeof value === 'string' ? [value] : [])))
  const still = named(after)
  return [...named(before)].flatMap((name) => (still.has(name) ? [] : (parseIdentifier(name) ?? [])))
}

/** To be called in the transaction that keeps what leaves `files` out: whatever becomes of the page, they are deleted some day. */
export async function noteUnneeded(store: Stores, vault: Identifier, files: Identifier[]): Promise<void> {
  if (files.length > 0) await done(store('device').put({ vault, files: [...new Set([...(await readNote(store, vault)), ...files])] } satisfies Note, noteName))
}

const readNote = async (store: Stores, vault: Identifier): Promise<Identifier[]> => {
  const note = await done<Note | undefined>(store('device').get(noteName))
  return note?.vault === vault ? note.files : []
}

/**
 * Has `storage` delete them, once it has the entry that says why, which is when nothing waits: another device would look for them until then. One that it refuses to delete is left to it. Nothing fails here: what was not
 * done because the storage is away is for the next time.
 */
export async function dropUnneeded(storage: Pick<VaultStorage, 'vault' | 'dropAttachment'>): Promise<void> {
  const files = await inTransaction('readonly', ['device', 'waiting'], async (store) => ((await done(store('waiting').count())) > 0 ? [] : readNote(store, storage.vault)))
  for (const file of files) {
    try {
      await storage.dropAttachment(file)
    } catch (error) {
      if (mayPass(error)) return
    }
    await inTransaction('readwrite', ['device'], async (store) => {
      if ((await vaultHere(store)) !== storage.vault) return
      const left = (await readNote(store, storage.vault)).filter((one) => one !== file)
      if (left.length > 0) await done(store('device').put({ vault: storage.vault, files: left } satisfies Note, noteName))
      else await done(store('device').delete(noteName))
    })
  }
}
