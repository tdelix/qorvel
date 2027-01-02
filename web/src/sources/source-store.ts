import type { Change } from '../changes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { sharedState } from '../journal-store.ts'
import { checkWriting, writeChanges, writeGesture } from '../profiles/lock.ts'
import { readAccess, type Access, type Overlay } from '../shared/shared.mjs'
import { attachments } from '../sync/sending.ts'
import { StorageUnreachable } from '../sync/storage.ts'
import { encoded } from './going.ts'
import { detailOf, usualRefreshMillis, type SourceDetail } from './source-detail.ts'
import { changedAccess, nameOf, type ResolvedSource, type SourceEntry } from './source-entry.ts'
import type { SealedFile } from './source-file.ts'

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

/** What was typed over a source: `entry` is null when what opens it was not touched, and holds nothing but what was typed. `isSerialGone`: the serial number is to be taken away. */
export type SourceEdit = { name: string; entry: SourceEntry | null; isSerialGone: boolean; offsetMinutes: number; refreshMillis: number }

/**
 * What came of it. `changed`: what opens the source is not what it was when it was shown, `now` being what there is; a part typed for one account is never written with the parts of
 * another. `isMoved` when each TV is to read its channels again, from another address or with another account. `same`: there was nothing to write.
 */
export type Edited = { kind: 'gone' | 'same' } | { kind: 'there'; name: string } | { kind: 'changed'; now: SourceDetail } | { kind: 'kept'; isMoved: boolean }

/**
 * Changes what `edit` says otherwise than `shown`, the source as whoever typed it saw it: what another device changed meanwhile, and was not touched here, stays. A field left empty is as it
 * was. Nothing is sent from here. Fails as `changedAccess`, or as `writeGesture`, does, with nothing changed.
 */
export async function editSource(vault: Identifier, shown: SourceDetail, edit: SourceEdit): Promise<Edited> {
  let edited: Edited = { kind: 'gone' }
  await writeGesture((state) => {
    const now = detailOf(state, shown.id)
    if (!now) return null
    const fields: Record<string, string | number> = {}
    const name = nameOf(edit.name)
    if (name && name !== shown.name) fields['name'] = name
    let isMoved = false
    if (edit.entry) {
      if (!now.access || !shown.access || opened(now.access) !== opened(shown.access)) {
        edited = { kind: 'changed', now }
        return null
      }
      const access = changedAccess(now.access, edit.entry, edit.isSerialGone)
      isMoved = opened(access) !== opened(now.access)
      const other = isMoved ? nameOfSame(access, state, shown.id) : null
      if (other !== null) {
        edited = { kind: 'there', name: other }
        return null
      }
      // Whole, its address and its secrets together.
      if (isMoved) fields['access'] = access.text
    }
    if (edit.offsetMinutes !== shown.offsetMinutes) fields['offset_minutes'] = edit.offsetMinutes
    if (edit.refreshMillis !== shown.refreshMillis) fields['refresh_interval_ms'] = edit.refreshMillis
    edited = Object.keys(fields).length === 0 ? { kind: 'same' } : { kind: 'kept', isMoved }
    return changesOf(`source/${shown.id}`, fields)
  }, vault)
  return edited
}

/**
 * Deletes `source` for the whole household, with all that hangs on it: every device refuses what is said of it from then on, and nothing brings it back. False when it was gone already.
 * Nothing is sent from here. Fails as `writeGesture` does.
 */
export async function deleteSource(vault: Identifier, source: string): Promise<boolean> {
  const made = await writeGesture((state) => (state.sources.some(({ id }) => id === source) ? [{ record: 'deleted_sources', element: encoded(source), isIn: true }] : null), vault)
  return made !== null
}

function newSource(source: string, fields: { name: string; access?: string }, { sources }: Overlay): Change[] {
  const dates = new Set(sources.map(({ createdAt }) => createdAt))
  // Their dates give the sources their order, the same on every device: no two have one.
  let createdAt = Date.now()
  while (dates.has(createdAt)) createdAt++
  return changesOf(`source/${source}`, { ...fields, stream_format: null, offset_minutes: 0, refresh_interval_ms: usualRefreshMillis, max_connections: null, created_at: createdAt })
}

const changesOf = (record: string, fields: Record<string, string | number | null>): Change[] => Object.entries(fields).map(([field, value]) => ({ record, field, value }))

/** What a source opens, whatever the order that its secrets were written in. */
const opened = ({ type, scheme, host, basePath, secrets }: Access): string =>
  JSON.stringify([type, scheme, host, basePath, ...secrets.map(({ name, value }) => [name, value]).sort(([one], [other]) => (one! < other! ? -1 : 1))])

/** `but`: a source that is not looked at. */
function nameOfSame(access: Access, { sources, writes }: Overlay, but?: string): string | null {
  const names = new Map(sources.filter(({ id }) => id !== but).map(({ id, name }) => [`source/${id}`, name]))
  for (const { record, field, value } of writes) {
    const name = names.get(record)
    if (name === undefined || field !== 'access' || typeof value !== 'string') continue
    const held = readAccess(value)
    if (held && opened(held) === opened(access)) return name
  }
  return null
}
