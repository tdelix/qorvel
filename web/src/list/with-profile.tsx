import type { ComponentChildren } from 'preact'
import { useState } from 'preact/hooks'
import type { KnownProfile } from '../shared/shared.mjs'
import { WhichProfile } from './list-screen.tsx'
import { keepProfile, profileToOpen } from './profile-choice.ts'

/** What `children` makes of the profile that is open in this browser, once it is known which one; `none` is what there is without any. */
export function WithProfile({ profiles, none, children }: { profiles: KnownProfile[]; none: string; children: (profile: KnownProfile, isAlone: boolean) => ComponentChildren }) {
  const [opened, setOpened] = useState(() => profileToOpen(profiles)?.id ?? null)
  const profile = profiles.find(({ id }) => id === opened) ?? profileToOpen(profiles)
  if (profiles.length === 0) return <p class="hint">{none}</p>
  if (profile) return <>{children(profile, profiles.length === 1)}</>
  return (
    <WhichProfile
      profiles={profiles}
      current={null}
      takesFocus={false}
      choose={(id) => {
        keepProfile(id)
        setOpened(id)
      }}
    />
  )
}
