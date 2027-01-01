import { openOwnDevice } from '../device-store.ts'
import type { Keyring } from '../crypto/keyring.ts'
import { onLeft } from '../leaving.ts'
import { Item, Source, type KnownSource, type Overlay, type SourceChannel } from '../shared/shared.mjs'
import { attachments } from '../sync/sending.ts'
import { isOfChild } from './item-menu.ts'
import { indexesOnDisk, type KeptIndex } from './kept-indexes.ts'
import { attachmentOf, openSourceIndex, type SourceIndex } from './source-index.ts'

/** A channel that came or went: `id` is what the overlay calls it. */
export type Moved = { id: string; name: string; country: string | null; theme: string | null }
export type Differences = { arrived: Moved[]; gone: Moved[] }
/** What changed in a source between the index that a profile knew and the one that is there `now`. */
export type SourceNews = Differences & { id: string; name: string; now: KeptIndex; known: KeptIndex }

/**
 * What `now` has that `former` had not, and the other way round. A channel that its provider gave another number, or that was read again under another account, has another key and the same
 * name: it neither came nor went. The adult ones are left out, as they are of the list.
 */
export function differences(source: string, former: SourceIndex, now: SourceIndex): Differences {
  const missingIn = (these: SourceChannel[], others: SourceChannel[]) => {
    const keys = new Set(others.map(({ key }) => key))
    return these.filter(({ key }) => !keys.has(key))
  }
  const [came, went] = [missingIn(now.channels, former.channels), missingIn(former.channels, now.channels)]
  if (came.length + went.length === 0) return { arrived: [], gone: [] }
  const areAdult = [adultsOf(former), adultsOf(now)]
  const told = (all: SourceChannel[], others: SourceChannel[]): Moved[] => {
    const names = new Map<string, number>()
    for (const { name } of others) names.set(name, (names.get(name) ?? 0) + 1)
    return all.flatMap((channel) => {
      const { key, name, shown = null, country = null, theme = null } = channel
      const same = names.get(name) ?? 0
      if (same > 0) names.set(name, same - 1)
      if (same > 0 || areAdult.some((isAdult) => isAdult(channel))) return []
      return [{ id: new Item('channel', [source, key]).id, name: shown ?? name, country, theme }]
    })
  }
  return { arrived: told(came, went), gone: told(went, came) }
}

/** Tells the channels that an index says to be adult: by themselves, by their group, or by another quality of the same channel. */
function adultsOf({ groups, channels }: SourceIndex): (channel: SourceChannel) => boolean {
  const ofAdults = new Set(groups.filter(({ adult }) => adult).map(({ key }) => key))
  const isAdult = ({ adult, group = null }: SourceChannel) => adult || (group !== null && ofAdults.has(group))
  /** Those of one line that name different programmes are different channels. */
  const lines = new Map<string, Set<string>>()
  for (const channel of channels) {
    if (!isAdult(channel) || !channel.line) continue
    lines.set(channel.line, (lines.get(channel.line) ?? new Set()).add(channel.tvgId ?? ''))
  }
  return (channel) => {
    const programmes = channel.line ? lines.get(channel.line) : undefined
    return isAdult(channel) || (programmes !== undefined && (!channel.tvgId || programmes.has('') || programmes.has(channel.tvgId)))
  }
}

/** The last ones that were read, by what they are between: Home asks for them at each visit. In memory alone, until the vault is left. */
const read = new Map<string, Differences>()
const mostRead = 8
onLeft(() => read.clear())

/**
 * What changed in each source since `profile` was told, as this browser keeps them, or as they were published since when it can be asked for. What changed for no channel is known from
 * then on. A child is told nothing of what does not show to it.
 */
export async function readNews(overlay: Overlay, profile: string): Promise<SourceNews[]> {
  const own = await openOwnDevice()
  if (!own) return []
  const { keyring } = own
  const isChild = isOfChild(overlay, profile)
  try {
    const all: SourceNews[] = []
    for (const source of overlay.sources) {
      const { id, name, index } = source
      if (index && (await indexesOnDisk.isNew(id, profile, index.digest)) && (await indexesOnDisk.read(id))?.place.digest !== index.digest) await bring(source, keyring)
      const known = await indexesOnDisk.readKnown(id, profile)
      const now = known && (await indexesOnDisk.read(id))
      if (!now) continue
      const between = JSON.stringify([id, known.place.digest, now.place.digest])
      let moved = read.get(between)
      if (!moved || (isChild && moved.arrived.length + moved.gone.length > 0)) {
        const [former, last] = [await opened(known, keyring), await opened(now, keyring)]
        // Nothing is told rather than everything.
        if (!former || !last) continue
        moved = differences(id, former, last)
        if (read.size >= mostRead) read.delete(read.keys().next().value!)
        read.set(between, moved)
        if (moved.arrived.length + moved.gone.length > 0 && isChild) {
          moved = { arrived: shownTo(profile, overlay, source, last, moved.arrived), gone: shownTo(profile, overlay, source, former, moved.gone) }
          if (moved.arrived.length + moved.gone.length === 0) continue
        }
      }
      if (moved.arrived.length + moved.gone.length > 0) all.push({ id, name, now, known, ...moved })
      else await indexesOnDisk.know(keyring.vault, id, profile, now, profilesOf(overlay))
    }
    return all
  } finally {
    keyring.close()
  }
}

export const profilesOf = ({ profiles }: Overlay): string[] => profiles.map(({ id }) => id)

/** Those of `moved` that show to `profile` when `source` delivers `index`. */
function shownTo(profile: string, overlay: Overlay, { id, createdAt }: KnownSource, { groups, channels }: SourceIndex, moved: Moved[]): Moved[] {
  if (moved.length === 0) return []
  const shown = new Set(overlay.list(profile, [new Source(id, createdAt, groups, channels)]).groups.flatMap(({ channels }) => channels.flatMap(({ id, qualities }) => [id, ...qualities])))
  return moved.filter(({ id }) => shown.has(id))
}

/** Asks for what was published of `source`, and keeps it. Without the storage, or when it does not open, there is what was there. */
async function bring({ id, index }: KnownSource, keyring: Keyring): Promise<void> {
  const storage = attachments()
  if (!index || storage?.vault !== keyring.vault) return
  try {
    const sealed = await storage.attachment(attachmentOf(index))
    if (!sealed) return
    await openSourceIndex(sealed, index, keyring)
    await indexesOnDisk.keep(keyring.vault, id, { place: index, sealed })
  } catch {
    // The list says what there is to say of it.
  }
}

async function opened({ place, sealed }: KeptIndex, keyring: Keyring): Promise<SourceIndex | null> {
  try {
    return await openSourceIndex(sealed, place, keyring)
  } catch {
    return null
  }
}
