import { useEffect, useState } from 'preact/hooks'
import { readSummary } from '../home/vault-summary.ts'
import { Down } from '../icons.tsx'
import { text } from '../language.ts'
import { onLeft } from '../leaving.ts'
import { Sheet } from '../sheet.tsx'
import { nameOfProfile } from '../profiles/profile-detail.ts'
import { goToProfile } from '../profiles/shut.tsx'
import { sending, writtenOver } from '../sync/sending.ts'
import { forgetProfile, knownProfiles, profileToOpen, tellProfiles } from './profile-choice.ts'

/** The profile that every screen is of, at the top of all of them: touched, it is changed. Nothing in a browser of no vault, nor when it does not open, which the screen tells. */
export function ProfileHere() {
  const [isAsked, ask] = useState(false)
  const { ended } = sending.value
  const written = writtenOver.value
  const [left, setLeft] = useState(0)
  useEffect(
    () =>
      onLeft(() => {
        forgetProfile()
        ask(false)
        setLeft((count) => count + 1)
      }),
    [],
  )
  useEffect(() => {
    let isLeft = false
    readSummary().then(
      (read) => {
        if (!isLeft) tellProfiles(read?.profiles ?? [])
      },
      () => {},
    )
    return () => {
      isLeft = true
    }
  }, [ended, written, left])
  const profiles = knownProfiles.value
  const profile = profileToOpen(profiles)
  if (profiles.length === 0) return null
  if (profile && profiles.length === 1) {
    return (
      <p class="who">
        <span aria-hidden="true">{nameOfProfile(profile)}</span>
        <span class="heard">{text('site_profile_here', nameOfProfile(profile))}</span>
      </p>
    )
  }
  return (
    <>
      <button type="button" class="who" aria-haspopup="dialog" aria-label={profile ? `${text('site_profile_here', nameOfProfile(profile))}. ${text('remote_do_switch_profile')}` : undefined} onClick={() => ask(true)}>
        <span>{profile ? nameOfProfile(profile) : text('site_profile_choose')}</span>
        <Down />
      </button>
      {isAsked && (
        <Sheet title={text('site_profile_ask')} close={() => ask(false)}>
          <div class="menu">
            {profiles.map(({ id, name }) => (
              <button
                key={id}
                type="button"
                aria-pressed={id === profile?.id}
                onClick={() => {
                  ask(false)
                  goToProfile(id)
                }}
              >
                {nameOfProfile({ name })}
              </button>
            ))}
          </div>
        </Sheet>
      )}
    </>
  )
}
