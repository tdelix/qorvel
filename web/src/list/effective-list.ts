import type { Keyring } from '../crypto/keyring.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import { Source, type IndexPlace, type Overlay, type ShownGroup, type ShownPlaylist } from '../shared/shared.mjs'
import { StorageRefusal, StorageUnreachable } from '../sync/storage.ts'
import type { VaultStorage } from '../sync/vault-storage.ts'
import { attachmentOf, openSourceIndex, type SourceIndex } from './source-index.ts'

/**
 * What the site has of a source. `waiting`: no device published its channels yet, or the storage does not have them; only a TV reads a source.
 * `unreadable`: what was published did not pass the checks, and nothing of it is shown. `unanswered`: it was published, and could not be asked for.
 */
export type SourceState = 'ready' | 'waiting' | 'unreadable' | 'unanswered'
export type ListedSource = { id: string; name: string; state: SourceState }

/** How the groups that are not the user's own are made. */
export const rankings = ['country', 'theme', 'country_theme'] as const
export type Ranking = (typeof rankings)[number]
export const readRanking = (code: string | null | undefined): Ranking | null => rankings.find((ranking) => ranking === code) ?? null

/** The list of a profile, in the ranking it chose. */
export type EffectiveList = {
  sources: ListedSource[]
  ranking: Ranking
  groups: ShownGroup[]
  /** The same list in another ranking: the user's own groups first, which none changes. */
  groupsBy(ranking: Ranking): ShownGroup[]
  playlists: ShownPlaylist[]
  showsNumbers: boolean
}

/** Of a source: the index opened last, and the one that was refused last, by the version of the keyring that did not open it. */
type Held = { digest: string; delivered: Source } | null
type Refused = { digest: string; version: number } | null

/** What the site has of the sources. `failure` is what the storage said, or that it did not answer, when some index could not be asked for. */
export type ReadSources = { sources: ListedSource[]; delivered: Source[]; failure: Error | null }

/** What the sources deliver, read from what the TV published. It is held in memory alone: closing the page forgets it. */
export class SourceIndexes {
  /** By source, with the digest that names each: what did not change is neither asked for nor opened again. */
  readonly #read = new Map<string, { held: Held; refused: Refused }>()

  /**
   * Those of the household, one after the other: an index takes much memory to open. One that does not come leaves the others there, and its own source as it was; the storage
   * is asked for nothing more when it is away, or refuses this device.
   */
  async refresh(overlay: Overlay, keyring: Keyring, storage: Pick<VaultStorage, 'attachment'>): Promise<ReadSources> {
    let failure: Error | null = null
    let isAway = false
    const sources: ListedSource[] = []
    const delivered: Source[] = []
    for (const { id, name, createdAt, index } of overlay.sources) {
      let { held, refused } = this.#read.get(id) ?? { held: null, refused: null }
      if (held && held.delivered.createdAt !== createdAt) held = null
      let state: SourceState = 'waiting'
      if (!index) held = null
      else if (held?.digest === index.digest) state = 'ready'
      else if (refused?.digest === index.digest && refused.version === keyring.version) state = 'unreadable'
      else {
        try {
          if (!isAway) {
            const read = await openIndex(index, keyring, storage)
            held = typeof read === 'object' ? { digest: index.digest, delivered: new Source(id, createdAt, read.groups, read.channels) } : null
            if (read === 'unreadable') refused = { digest: index.digest, version: keyring.version }
            state = typeof read === 'object' ? 'ready' : read
          }
        } catch (error) {
          if (!(error instanceof StorageRefusal || error instanceof StorageUnreachable)) throw error
          failure ??= error
          isAway = error instanceof StorageUnreachable || error.status < 500
        }
        if (failure && state === 'waiting') state = held ? 'ready' : 'unanswered'
      }
      this.#read.set(id, { held, refused })
      if (held && state === 'ready') delivered.push(held.delivered)
      sources.push({ id, name, state })
    }
    const there = new Set(sources.map(({ id }) => id))
    for (const id of [...this.#read.keys()]) if (!there.has(id)) this.#read.delete(id)
    return { sources, delivered, failure }
  }
}

async function openIndex(index: IndexPlace, keyring: Keyring, storage: Pick<VaultStorage, 'attachment'>): Promise<SourceIndex | 'waiting' | 'unreadable'> {
  try {
    const sealed = await storage.attachment(attachmentOf(index))
    return sealed ? await openSourceIndex(sealed, index, keyring) : 'waiting'
  } catch (error) {
    if (!(error instanceof RefusedBytes)) throw error
    return 'unreadable'
  }
}

/** What `profile` sees of `delivered`, by country until it chose otherwise, as on a TV. */
export function effectiveList(overlay: Overlay, profile: string, { sources, delivered }: Pick<ReadSources, 'sources' | 'delivered'>): EffectiveList {
  const { ranking: chosen, showsNumbers } = overlay.layoutOf(profile)
  const ranking = readRanking(chosen) ?? 'country'
  const { groups, playlists } = overlay.list(profile, delivered)
  const groupsBy = (ranking: Ranking) => groups.filter(({ grouping }) => (grouping ?? null) === null || grouping === ranking)
  return { sources, ranking, groups: groupsBy(ranking), groupsBy, playlists, showsNumbers }
}
