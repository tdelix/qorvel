import { useMemo } from 'preact/hooks'
import { text } from '../language.ts'
import { ToldLast, useLast, type Told } from '../list/told.tsx'
import { WithList, type Listed, type MakeOn } from '../list/vault-list.tsx'
import { WithProfile } from '../list/with-profile.tsx'
import { SettingValue, type KnownProfile } from '../shared/shared.mjs'
import { controls, headings, type Choose, type Value } from './controls.tsx'
import { ofProfile } from './registry.ts'
import { useSought } from './sought.ts'

/** The settings of the open profile, the same on all its devices. Those of this browser are elsewhere. */
export const ProfileSettings = () => (
  <WithList>
    {(listed, makeOn) => (
      <WithProfile overlay={listed.overlay} none={text('site_profiles_none')}>
        {(profile) => <OfProfile key={profile.id} {...listed} makeOn={makeOn} profile={profile} />}
      </WithProfile>
    )}
  </WithList>
)

const gone: Told = { words: () => text('site_setting_gone'), undo: null }

function OfProfile({ overlay, isMissing, makeOn, profile }: Listed & { makeOn: MakeOn; profile: KnownProfile }) {
  const { told, tell, takeBack, forget } = useLast()
  const values = useMemo(() => new Map(overlay.settingsOf(profile.id).map(({ key, value }) => [key, (value ?? null) as Value])), [overlay, profile.id])
  const layout = useMemo(() => overlay.layoutOf(profile.id), [overlay, profile.id])
  const choose: Choose = (chosen, words) => {
    // Written again, it would win over what another device chooses meanwhile.
    if (Object.entries(chosen).every(([key, value]) => values.get(key) === value)) return
    void tell(async () => {
      const undo = await makeOn(profile.id, (gestures) => gestures.choose(Object.entries(chosen).map(([key, value]) => new SettingValue(key, value))) ?? null)
      return undo ? { words, undo } : gone
    })
  }
  useSought()
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      <p class="hint">{text('site_profile_settings_shared')}</p>
      {[...ofProfile].map(([heading, keys]) => (
        <section key={heading} aria-labelledby={`settings-${heading}`}>
          <h2 id={`settings-${heading}`}>{text(headings[heading]!)}</h2>
          {keys.map((key) => {
            const Control = controls[key]!
            return (
              <div key={key} id={`setting-${key}`}>
                <Control values={values} layout={layout} choose={choose} />
              </div>
            )
          })}
        </section>
      ))}
      <ToldLast told={told} takeBack={takeBack} forget={forget} />
    </>
  )
}
