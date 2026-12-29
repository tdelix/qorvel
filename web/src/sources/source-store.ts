import type { Change } from '../changes.ts'
import { checkWriting, sharedState, writeChanges } from '../journal-store.ts'
import { readAccess, type Access, type Overlay } from '../shared/shared.mjs'
import { attachments } from '../sync/sending.ts'
import { StorageUnreachable } from '../sync/storage.ts'
import type { ResolvedSource } from './source-entry.ts'
import type { SealedFile } from './source-file.ts'

/** How often the app refreshes a source until the user chooses. */
const refreshIntervalMillis = 24 * 60 * 60 * 1000

/**
 * Keeps a new source, sealed, among the changes that the other devices are to be told of. One that has this address and these secrets already stays as it is and
 * alone: its name is given then, and null when the source is new. Nothing is sent from here. Fails as `writeChanges` does.
 */
export async function keepSource({ name, access }: ResolvedSource): Promise<string | null> {
  const state = await sharedState()
  const former = nameOfSame(access, state)
  if (former !== null) return former
  await writeChanges(newSource(crypto.randomUUID(), { name, access: access.text }, state))
  return null
}

/** Those that a storage was asked to keep: it may have them, whatever it answered. */
const tried = new WeakSet<SealedFile>()

/**
 * Has the storage keep `file`, then keeps the source that it is, called `name`, as `keepSource` does. In this order: a device that hears of the source finds its file. Fails as
 * the storage does, or as `writeChanges` does, with nothing kept here: the same `file` may be given again, whatever the storage has of it.
 */
export async function keepFile(name: string, file: SealedFile): Promise<void> {
  const { vault, identifier, sealed, attachment } = file
  const storage = attachments()
  if (!storage) throw new StorageUnreachable()
  if (storage.vault !== vault) throw new Error('this storage is of another vault')
  await checkWriting(vault)
  tried.add(file)
  await storage.putAttachment(identifier, sealed)
  const source = crypto.randomUUID()
  // The browser may be of another vault by now: nothing of this one is to be told there.
  // Without an address: a device that does not know of files waits for one, and opens nothing.
  await writeChanges([...newSource(source, { name }, await sharedState()), ...changesOf(`source_file/${source}`, attachment)], vault, { identifier, sealed })
}

/** Has the storage forget a file that no source names. One that it never had, or that it does not delete, is no matter; nor is the one of a vault that was left. */
export async function forgetFile(file: SealedFile): Promise<void> {
  const storage = attachments()
  if (tried.has(file) && storage?.vault === file.vault) await storage.dropAttachment(file.identifier).catch(() => {})
}

function newSource(source: string, fields: { name: string; access?: string }, { sources }: Overlay): Change[] {
  const dates = new Set(sources.map(({ createdAt }) => createdAt))
  // Their dates give the sources their order, the same on every device: no two have one.
  let createdAt = Date.now()
  while (dates.has(createdAt)) createdAt++
  return changesOf(`source/${source}`, { ...fields, stream_format: null, offset_minutes: 0, refresh_interval_ms: refreshIntervalMillis, max_connections: null, created_at: createdAt })
}

const changesOf = (record: string, fields: Record<string, string | number | null>): Change[] => Object.entries(fields).map(([field, value]) => ({ record, field, value }))

/** What a source opens, whatever the order that its secrets were written in. */
const opened = ({ type, scheme, host, basePath, secrets }: Access): string =>
  JSON.stringify([type, scheme, host, basePath, ...secrets.map(({ name, value }) => [name, value]).sort(([one], [other]) => (one! < other! ? -1 : 1))])

function nameOfSame(access: Access, { sources, writes }: Overlay): string | null {
  const names = new Map(sources.map(({ id, name }) => [`source/${id}`, name]))
  for (const { record, field, value } of writes) {
    const name = names.get(record)
    if (name === undefined || field !== 'access' || typeof value !== 'string') continue
    const held = readAccess(value)
    if (held && opened(held) === opened(access)) return name
  }
  return null
}
