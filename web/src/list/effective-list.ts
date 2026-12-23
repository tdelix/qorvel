import type { Keyring } from '../crypto/keyring.ts'
import { RefusedBytes } from '../crypto/refused.ts'
import { Source, type IndexPlace, type Overlay, type ShownGroup, type ShownPlaylist } from '../shared/shared.mjs'
import type { VaultStorage } from '../sync/vault-storage.ts'
import { attachmentOf, openSourceIndex, type SourceIndex } from './source-index.ts'

/**
 * What the site has of a source. `waiting`: no device published its channels yet, or the storage does not have them; only a TV reads a source.
 * `unreadable`: what was published did not pass the checks, and nothing of it is shown.
 */
export type SourceState = 'ready' | 'waiting' | 'unreadable'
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

type Read = Map<string, { digest: string; delivered: Source }>

/** What the sources deliver, read from what the TV published. It is held in memory alone: closing the page forgets it. */
export class SourceIndexes {
  /** By source, with the digest that names each: what did not change is neither asked for nor opened again. */
  #read: Read = new Map()

  /** Those of the household, one after the other: an index takes much memory to open. Fails as the storage does. */
  async refresh(overlay: Overlay, keyring: Keyring, storage: Pick<VaultStorage, 'attachment'>): Promise<{ sources: ListedSource[]; delivered: Source[] }> {
    const next: Read = new Map()
    const sources: ListedSource[] = []
    for (const { id, name, createdAt, index } of overlay.sources) {
      const held = this.#read.get(id)
      let state: SourceState = 'waiting'
      if (index) {
        let delivered = held?.digest === index.digest && held.delivered.createdAt === createdAt ? held.delivered : null
        if (!delivered) {
          const read = await this.#open(index, keyring, storage)
          if (read !== 'waiting') state = 'unreadable'
          if (typeof read === 'object') delivered = new Source(id, createdAt, read.groups, read.channels)
        }
        if (delivered) {
          state = 'ready'
          next.set(id, { digest: index.digest, delivered })
        }
      }
      sources.push({ id, name, state })
    }
    this.#read = next
    return { sources, delivered: [...next.values()].map(({ delivered }) => delivered) }
  }

  async #open(index: IndexPlace, keyring: Keyring, storage: Pick<VaultStorage, 'attachment'>): Promise<SourceIndex | 'waiting' | 'unreadable'> {
    try {
      const sealed = await storage.attachment(attachmentOf(index))
      return sealed ? await openSourceIndex(sealed, index, keyring) : 'waiting'
    } catch (error) {
      if (!(error instanceof RefusedBytes)) throw error
      return 'unreadable'
    }
  }
}

/** What `profile` sees of `delivered`, by country until it chose otherwise, as on a TV. */
export function effectiveList(overlay: Overlay, profile: string, { sources, delivered }: { sources: ListedSource[]; delivered: Source[] }): EffectiveList {
  const { ranking: chosen, showsNumbers } = overlay.layoutOf(profile)
  const ranking = readRanking(chosen) ?? 'country'
  const { groups, playlists } = overlay.list(profile, delivered)
  const groupsBy = (ranking: Ranking) => groups.filter(({ grouping }) => (grouping ?? null) === null || grouping === ranking)
  return { sources, ranking, groups: groupsBy(ranking), groupsBy, playlists, showsNumbers }
}
