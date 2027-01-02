import type { ComponentChildren } from 'preact'
import { isShut } from '../profiles/lock.ts'
import { Shut } from '../profiles/shut.tsx'
import type { KnownProfile, Overlay } from '../shared/shared.mjs'
import { WhichProfile } from './list-screen.tsx'
import { profileToOpen } from './profile-choice.ts'

/** What `children` makes of the profile that is open in this browser, once it is known which one and its PIN was given if it is to be; `none` is what there is without any. */
export function WithProfile({ overlay, none, children }: { overlay: Overlay; none: string; children: (profile: KnownProfile, isAlone: boolean) => ComponentChildren }) {
  const { profiles } = overlay
  const profile = profileToOpen(profiles)
  if (profiles.length === 0) return <p class="hint">{none}</p>
  if (!profile) return <WhichProfile overlay={overlay} />
  if (isShut(overlay, profile.id)) return <Shut profile={profile} />
  return <>{children(profile, profiles.length === 1)}</>
}
