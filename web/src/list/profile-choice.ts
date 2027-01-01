import { signal, type ReadonlySignal } from '@preact/signals'
import type { KnownProfile } from '../shared/shared.mjs'
import { ofPage, readChoice, saveChoice } from '../saved.ts'
import { readRanking, type Ranking } from './effective-list.ts'

// What this browser alone knows: nothing of it is written in the vault. Identifiers only, no name.

const known = signal<KnownProfile[]>([])
/** Those of the vault, as whoever read it last told them: none until then, and none once it is left. */
export const knownProfiles: ReadonlySignal<KnownProfile[]> = known
export function tellProfiles(profiles: KnownProfile[]): void {
  if (profiles.length === 0) chosen.value = readHere()
  known.value = profiles
}

/**
 * The one of this page, then the last one of the browser. Read again, a page stays on its own: a child does not leave its profile so because another page was let out of it. A new page
 * begins on the last one of the browser: a known limit, whoever left the child on one of them, and gave the browser back, has to choose the child again.
 */
const readHere = () => ofPage.read('profile') ?? readChoice('profile')
const chosen = signal(readHere())
if (chosen.peek() !== null) ofPage.save('profile', chosen.peek())
/** Once the vault is left. */
export function forgetProfile(): void {
  ofPage.save('profile', null)
  tellProfiles([])
}
/** The last one chosen here, which may be gone since. */
export const chosenHere: ReadonlySignal<string | null> = chosen

/** The one to open: the last one chosen here, or the only one there is. Null when the user is to be asked. A view that calls it follows what is chosen. */
export function profileToOpen(profiles: KnownProfile[]): KnownProfile | null {
  return profiles.find(({ id }) => id === chosen.value) ?? (profiles.length === 1 ? profiles[0]! : null)
}

export function keepProfile(id: string): void {
  saveChoice('profile', id)
  ofPage.save('profile', id)
  chosen.value = id
}

/** How `profile` was last ranked here, null when it is as on the TV. */
export const rankingHere = (profile: string): Ranking | null => readRanking(readChoice(`ranking.${profile}`))
export const keepRanking = (profile: string, ranking: Ranking): void => saveChoice(`ranking.${profile}`, ranking)
