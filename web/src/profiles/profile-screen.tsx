import { useMemo, useState } from 'preact/hooks'
import { CarefulDeletion } from '../careful-deletion.tsx'
import { Chevron } from '../icons.tsx'
import { text } from '../language.ts'
import type { Gesture } from '../list/gesture.ts'
import { NameSheet } from '../list/name-sheet.tsx'
import { profileToOpen } from '../list/profile-choice.ts'
import { ToldLast, useLast, type Told } from '../list/told.tsx'
import { WithList, type Listed, type MakeOn } from '../list/vault-list.tsx'
import { addresses, profileShown } from '../navigation.ts'
import { chosenAs, Choices } from '../settings/controls.tsx'
import type { Overlay } from '../shared/shared.mjs'
import { goingWith } from '../sources/going.ts'
import { tellOn } from '../sources/told-next.tsx'
import { howTold, sendChanges } from '../sync/sending.ts'
import { HeldBack } from './held-back.tsx'
import { allowed, isHeld, isPassFor, knowPin, NotAllowed, passFor, writeGesture, type Pass } from './lock.ts'
import type { KeptPin } from './pin.ts'
import { detailOf, nameOfProfile, type ProfileDetail } from './profile-detail.ts'
import { deleted, isLastAdult, renamed, withCap, withPin, type Refusal } from './profile-gestures.ts'
import { NewPinSheet } from './profile-sheets.tsx'
import { aboutProfile } from './profiles-screen.tsx'
import type { Guarded } from './whose-pin.ts'

/** One profile of the household, whichever the address names. */
export const ProfileScreen = () => (
  <WithList>
    {(listed, makeOn) => {
      const profile = detailOf(listed.overlay, profileShown.value)
      return profile ? <OfProfile key={profile.id} {...listed} makeOn={makeOn} profile={profile} /> : <Gone />
    }}
  </WithList>
)

const Gone = () => (
  <>
    <p class="hint">{text('site_profile_gone')}</p>
    <a class="secondary" href={addresses.profiles}>
      {text('profiles_title')}
    </a>
  </>
)

const refusals = { gone: 'site_profile_gone', changed: 'site_profile_changed', last: 'site_profile_last', capped: 'profiles_pin_needed', noPin: 'site_profile_cap_pin', ofChild: 'site_profile_child_pin' } as const satisfies Record<Refusal, string>

/** Those that the app offers. */
const usualCaps = [6, 10, 12, 14, 16]
const capName = (cap: string | null) => (cap === null ? text('profiles_cap_none') : text('profiles_cap_years', Number(cap)))

function OfProfile({ overlay, vault, isMissing, makeOn, profile }: Listed & { makeOn: MakeOn; profile: ProfileDetail }) {
  const { told, tell, takeBack, forget } = useLast()
  /** What is open of it, of the profile as it was then: what another device makes of it meanwhile stays. */
  const [opened, open] = useState<{ what: 'name'; shown: ProfileDetail } | { what: 'pin' | 'deletion'; shown: ProfileDetail; pass: Pass } | null>(null)
  const rename = async () => {
    if (await allowed()) open({ what: 'name', shown: profile })
  }
  const start = async (what: 'pin' | 'deletion') => {
    const pass = await passFor(profile.id, what)
    if (pass) open({ what, shown: profile, pass })
  }
  const close = () => open(null)
  const make = async (edit: (state: Overlay) => Gesture | Refusal, words: () => string, isTakenBack = true): Promise<Told> => {
    let why: Refusal | null = null
    const undo = await makeOn(profile.id, (_, state) => {
      const made = edit(state)
      why = typeof made === 'string' ? made : null
      return typeof made === 'string' ? null : made
    })
    if (undo) return { words, undo: isTakenBack ? undo : null, whyNotUndone: () => text('site_profile_changed') }
    return { words: () => text(refusals[why ?? 'changed']), undo: null }
  }
  /** `make` of what may ask for the PIN of the profile, unless `former` was given for it. */
  const guarded = async (what: Guarded, edit: (state: Overlay) => Gesture | Refusal, words: () => string, isTakenBack = true, former?: Pass): Promise<Told> => {
    const pass = await passFor(profile.id, what, former)
    if (!pass) throw new NotAllowed()
    // Of the state that is changed: another device may have given it a PIN since.
    return make((state) => (isPassFor(state, profile.id, what, pass) ? edit(state) : 'changed'), words, isTakenBack)
  }
  const here = profileToOpen(overlay.profiles)
  const name = nameOfProfile(profile)
  const { isChild, pin, cap } = profile
  const caps = [...new Set([...usualCaps, ...(cap === null ? [] : [cap])])].sort((one, other) => one - other)
  if (here && isHeld(overlay, here.id)) {
    return (
      <>
        <h2 class="question name">{name}</h2>
        <p class="hint">{aboutProfile(profile)}</p>
        <HeldBack why="site_profile_child" />
      </>
    )
  }
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      <h2 class="question name">{name}</h2>
      <p class="hint">{aboutProfile(profile)}</p>
      <button type="button" class="row" aria-haspopup="dialog" onClick={() => void rename()}>
        <span>
          <b>{text('profiles_name')}</b>
          <small>{name}</small>
        </span>
        <Chevron />
      </button>
      {(pin || cap !== null) && (
        <Choices
          title={text('profiles_cap')}
          about={text('profiles_cap_help')}
          current={cap === null ? null : `${cap}`}
          choices={[null, ...caps].map((one) => ({ value: one === null ? null : `${one}`, name: capName(one === null ? null : `${one}`) }))}
          choose={(value) => {
            const chosen = value === null ? null : Number(value)
            if (chosen !== cap) void tell(() => guarded('cap', (state) => withCap(state, profile, chosen), () => chosenAs(text('profiles_cap'), capName(value))))
          }}
        />
      )}
      <h2>{text('pin_label')}</h2>
      <p class="hint">{text('site_pin_guard')}</p>
      <button type="button" class="secondary next" onClick={() => void start('pin')}>
        {text(pin ? 'profiles_pin_change' : 'profiles_pin_make')}
      </button>
      {pin && !isChild && cap === null && (
        <button type="button" class="secondary next" onClick={() => void tell(() => guarded('noPin', (state) => withPin(state, profile, null), () => text('profiles_pin_removed')))}>
          {text('profiles_pin_remove')}
        </button>
      )}
      {(isChild || !pin || cap !== null) && <p class="hint">{text(!pin ? (cap === null ? 'site_profile_cap_pin' : 'site_profile_cap_bare') : isChild ? 'site_profile_child_pin' : 'profiles_pin_needed')}</p>}
      {isLastAdult(overlay, profile.id) ? (
        <p class="hint">{text('site_profile_last')}</p>
      ) : (
        <button type="button" class="secondary lost next" onClick={() => void start('deletion')}>
          {text('site_profile_delete')}
        </button>
      )}
      {opened?.what === 'name' && (
        <NameSheet
          question={{ title: text('menu_rename'), about: null, label: text('profiles_name'), proposed: nameOfProfile(opened.shown), isToReplace: false, hasOriginal: false }}
          save={(typed) => {
            close()
            if (typed === opened.shown.name) return
            void tell(() => make((state) => renamed(state, opened.shown, typed!), () => text('site_list_renamed', typed!)))
          }}
          close={close}
        />
      )}
      {opened?.what === 'pin' && (
        <NewPinSheet
          name={nameOfProfile(opened.shown)}
          save={async (kept: KeptPin) => {
            const end = await guarded('pin', (state) => withPin(state, opened.shown, kept), () => text('profiles_pin_saved'), false, opened.pass)
            knowPin(overlay, kept)
            close()
            void tell(async () => end)
          }}
          close={close}
        />
      )}
      {opened?.what === 'deletion' && <Deletion overlay={overlay} vault={vault.identifier} isMissing={isMissing} profile={opened.shown} pass={opened.pass} close={close} />}
      <ToldLast told={told} takeBack={takeBack} forget={forget} />
    </>
  )
}

const deletedAs = { everywhere: 'site_profile_deleted', later: 'site_profile_deleted_later', here: 'site_profile_deleted_here' } as const

function Deletion({ overlay, vault, isMissing, profile, pass: former, close }: Pick<Listed, 'overlay' | 'isMissing'> & { vault: Listed['vault']['identifier']; profile: ProfileDetail; pass: Pass; close(): void }) {
  const going = useMemo(() => goingWith(overlay, { profile: profile.id }, Date.now()), [overlay, profile.id])
  const name = nameOfProfile(profile)
  const does = async () => {
    const pass = await passFor(profile.id, 'deletion', former)
    if (!pass) throw new NotAllowed()
    let isLast = false
    let isShut = false
    await writeGesture((state) => {
      isShut = !isPassFor(state, profile.id, 'deletion', pass)
      if (isShut) return null
      const changes = deleted(state, profile.id)
      isLast = changes === 'last'
      // One that another device deleted meanwhile is gone as well.
      return typeof changes === 'string' ? null : changes
    }, vault)
    if (isShut) return text('site_profile_changed')
    if (isLast) return text('site_profile_last')
    void sendChanges()
    // The others hear of it once the storage does: it may be found not to while this is told.
    tellOn('profiles', () => text(deletedAs[howTold()], name))
    // Going back from there does not come back to what is gone.
    location.replace(addresses.profiles)
    return null
  }
  return (
    <CarefulDeletion
      title={text('profiles_delete_ask', name)}
      about={text('site_profile_delete_everywhere')}
      goes={text('site_profile_delete_goes')}
      going={going}
      rest={text('site_profile_delete_rest')}
      after={[text('site_profile_delete_stays'), ...(isMissing ? [text('site_source_delete_partial')] : []), text(profile.isChild ? 'site_profile_delete_later_child' : 'site_profile_delete_later'), text('site_profile_delete_backup')]}
      does={does}
      close={close}
    />
  )
}
