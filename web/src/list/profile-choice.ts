import type { KnownProfile } from '../shared/shared.mjs'
import { readChoice, saveChoice } from '../saved.ts'
import { readRanking, type Ranking } from './effective-list.ts'

// What this browser alone knows: nothing of it is written in the vault. Identifiers only, no name.

/** The one to open: the last one chosen here, or the only one there is. Null when the user is to be asked. */
export function profileToOpen(profiles: KnownProfile[]): KnownProfile | null {
  const chosen = readChoice('profile')
  return profiles.find(({ id }) => id === chosen) ?? (profiles.length === 1 ? profiles[0]! : null)
}

export const keepProfile = (id: string): void => saveChoice('profile', id)

/** How `profile` was last ranked here, null when it is as on the TV. */
export const rankingHere = (profile: string): Ranking | null => readRanking(readChoice(`ranking.${profile}`))
export const keepRanking = (profile: string, ranking: Ranking): void => saveChoice(`ranking.${profile}`, ranking)
