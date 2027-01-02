import { useEffect, useState } from 'preact/hooks'
import { Chevron } from '../icons.tsx'
import { text } from '../language.ts'
import { tellLocked } from '../leaving.ts'
import { profileToOpen } from '../list/profile-choice.ts'
import { ToldLast, useLast } from '../list/told.tsx'
import { WithList, type Listed, type MakeOn } from '../list/vault-list.tsx'
import { profileAddress } from '../navigation.ts'
import { chosenAs } from '../settings/controls.tsx'
import { takeTold } from '../sources/told-next.tsx'
import { HeldBack } from './held-back.tsx'
import { allowed, isAnyGiven, isHeld, isOpened, knowPin, lockNow, openVisit } from './lock.ts'
import type { KeptPin } from './pin.ts'
import { detailsOf, nameOfProfile, type ProfileDetail } from './profile-detail.ts'
import { created } from './profile-gestures.ts'
import { NewProfileSheet } from './profile-sheets.tsx'

/** The profiles of the household, the same on all its devices. */
export const Profiles = () => <WithList>{(listed, makeOn) => <All {...listed} makeOn={makeOn} />}</WithList>

export const aboutProfile = ({ isChild, pin, cap }: ProfileDetail): string =>
  [text(isChild ? 'profiles_child' : 'site_profile_adult'), text(pin ? 'site_profile_with_pin' : 'site_profile_without_pin'), cap !== null && chosenAs(text('profiles_cap'), text('profiles_cap_years', cap))].filter(Boolean).join(' · ')

function All({ overlay, isMissing, makeOn }: Listed & { makeOn: MakeOn }) {
  const profiles = detailsOf(overlay)
  const here = profileToOpen(overlay.profiles)
  const { told, tell, takeBack, forget } = useLast()
  // Once there is a place for it, for it to be read aloud.
  useEffect(() => {
    const last = takeTold('profiles')
    if (last) void tell(async () => last)
  }, [])
  const [adding, add] = useState<'adult' | 'child' | null>(null)
  const start = async (kind: 'adult' | 'child') => {
    if (await allowed()) add(kind)
  }
  const save = async (name: string, pin: KeptPin | null) => {
    const isChild = adding === 'child'
    await makeOn('', (_, state) => ({ changes: created(state, crypto.randomUUID(), { name, isChild, pin }), undo: [] }))
    // Whoever chose it knows it.
    if (pin) knowPin(overlay, pin)
    if (isChild) openVisit()
    add(null)
    void tell(async () => ({ words: () => text('site_profile_made', name), undo: null }))
  }
  const hasChild = profiles.some(({ isChild }) => isChild)
  /** One that lets whoever is there around the PIN of the child, in the app. */
  const open = hasChild ? profiles.find(({ isChild, pin }) => !isChild && !pin) : undefined
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      <p class="hint">{text('site_profiles_about')}</p>
      {profiles.map((profile) => (
        <a key={profile.id} class="row profile" href={profileAddress(profile.id)}>
          <span>
            <b>{nameOfProfile(profile)}</b>
            <small>{aboutProfile(profile)}</small>
            {profile.id === here?.id && <small class="standing">{text('profiles_current')}</small>}
          </span>
          <Chevron />
        </a>
      ))}
      {here && isHeld(overlay, here.id) ? (
        <HeldBack why="site_profile_child" />
      ) : profiles.length === 0 && isMissing ? (
        <p class="hint">{text('site_profile_no_profile')}</p>
      ) : (
        <>
          <button type="button" class="secondary next add" onClick={() => void start('adult')}>
            {text('profiles_add')}
          </button>
          {/* The first one is of an adult: it is what changes the others. */}
          {profiles.length > 0 && (
            <button type="button" class="secondary next add" onClick={() => void start('child')}>
              {text('profiles_add_child')}
            </button>
          )}
          {open && (
            <div class="card">
              <b class="name">{text('profiles_advice', nameOfProfile(open))}</b>
              <small>{text('profiles_advice_why')}</small>
            </div>
          )}
          {profiles.some(({ isChild, pin }) => isChild || pin) && <Guard lock={() => void tell(async () => ({ words: () => text('site_pin_locked'), undo: null }))} />}
        </>
      )}
      {adding && <NewProfileSheet isChild={adding === 'child'} save={save} close={() => add(null)} />}
      <ToldLast told={told} takeBack={takeBack} forget={forget} />
    </>
  )
}

/** What the PIN is for, and the end of what it opened. */
const Guard = ({ lock }: { lock(): void }) => (
  <>
    <p class="hint">{text('site_pin_guard')}</p>
    {isAnyGiven.value && (
      <>
        {isOpened.value && <p class="hint">{text('site_pin_open')}</p>}
        <button
          type="button"
          class="secondary"
          onClick={() => {
            lockNow()
            // On the other pages of this browser too.
            tellLocked()
            lock()
            document.querySelector('h1')?.focus()
          }}
        >
          {text('site_pin_lock')}
        </button>
      </>
    )}
  </>
)
