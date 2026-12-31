import { useMemo, useRef, useState } from 'preact/hooks'
import { Jumps } from '../jumps.tsx'
import { plural, text } from '../language.ts'
import { ToldLast, useLast, type Told } from '../list/told.tsx'
import { WithList, type Listed, type MakeOn, type OtherDevice } from '../list/vault-list.tsx'
import { WithProfile } from '../list/with-profile.tsx'
import { addresses, deviceShown } from '../navigation.ts'
import { chosenAs, Choices, controls, headings as ofProfile, type Chosen } from '../settings/controls.tsx'
import { emptyOverlay, Layout, type Gestures, type KnownProfile } from '../shared/shared.mjs'
import { chooseOn } from './device-gestures.ts'
import { DeviceSettings, type Edit, type OwnSetting, type Standing } from './device-settings.ts'
import { isBrowser } from './members.ts'
import { TakeOut } from './take-out.tsx'
import { hasName, levelName, offerOf } from './offers.ts'

/** One device of the vault, with what may be chosen for it, as if in front of it. */
export const Device = () => (
  <WithList>
    {(listed, makeOn) => {
      const device = listed.devices.find(({ identifier }) => identifier === deviceShown.value)
      if (!device) return <Gone />
      return (
        <>
          <WithProfile profiles={listed.overlay.profiles} none={text('site_profiles_none')}>
            {(opened) => <OfDevice key={`${device.identifier} ${opened.id}`} {...listed} makeOn={makeOn} device={device} opened={opened} />}
          </WithProfile>
          <TakeOut vault={listed.vault} device={device.identifier} />
        </>
      )
    }}
  </WithList>
)

const Gone = () => (
  <>
    <p class="hint">{text('site_device_gone')}</p>
    <a class="secondary" href={addresses.devices}>
      {text('site_devices')}
    </a>
  </>
)

/** The headings, in the order they are shown, by their name in the registry. */
const headings = {
  ...ofProfile,
  picture: 'site_device_picture',
  remote: 'settings_section_buttons',
  app: 'settings_section_application',
} as const

const standings = { waiting: 'site_device_is_waiting', applied: 'site_device_applied', refused: 'site_device_refused' } as const
const standingOf = (standing: Standing): string | null => (standing === 'settled' ? null : text(standings[standing]))

/** What each setting of a profile is called by the button that keeps it on the device. */
export const ownTitles: Record<string, 'settings_app_language' | 'settings_audio' | 'settings_subtitles' | 'settings_colors_accent' | 'settings_colors_background' | 'settings_ranking' | 'groups_title' | 'settings_qualities' | 'settings_short_names' | 'settings_numbers'> = {
  ui_language: 'settings_app_language',
  audio_languages: 'settings_audio',
  subtitle_languages: 'settings_subtitles',
  accent: 'settings_colors_accent',
  background: 'settings_colors_background',
  ranking: 'settings_ranking',
  group_mode: 'groups_title',
  group_variants: 'settings_qualities',
  simple_names: 'settings_short_names',
  show_numbers: 'settings_numbers',
}

const changedSince: Told = { words: () => text('site_device_changed'), undo: null }

function OfDevice({ overlay, devices, isMissing, makeOn, device, opened }: Listed & { makeOn: MakeOn; device: OtherDevice; opened: KnownProfile }) {
  const [chosenProfile, setProfile] = useState(opened.id)
  const profile = overlay.profiles.find(({ id }) => id === chosenProfile) ?? opened
  const settings = useMemo(() => new DeviceSettings(overlay, opened.id), [overlay, opened.id])
  const { told, tell, takeBack, forget } = useLast()
  const sections = useRef<HTMLDivElement>(null)
  const its = device.identifier
  const card = settings.card(its)
  const level = levelName(card?.renderLevel ?? null)

  const make = (words: () => string, edit: (now: DeviceSettings, gestures: Gestures) => Edit | null) =>
    void tell(async () => {
      const undo = await makeOn(profile.id, (gestures, state) => edit(new DeviceSettings(state, opened.id), gestures))
      return undo ? { words, undo, whyNotUndone: () => text('site_device_not_undone') } : changedSince
    })
  const forDevice = (words: () => string) => () => text('site_device_asked', words(), device.name)

  if (!card) {
    return (
      <>
        <h2 class="question">{device.name}</h2>
        <p class="hint">{text(isBrowser(device) ? 'site_device_browser_about' : 'site_device_old_about')}</p>
      </>
    )
  }

  const own = settings.own(its, profile.id)
  const values = new Map(own.map(({ key, value }) => [key, value]))
  const layout = layoutOf(own)
  const choose: Chosen['choose'] = (chosen, words) => {
    if (Object.entries(chosen).every(([key, value]) => values.get(key) === value)) return
    const isOwn = own.some((one) => one.isOwn && one.key in chosen)
    make(isOwn ? forDevice(words) : words, (now, gestures) => chooseOn({ settings: now, device: its, profile: profile.id }, chosen, gestures))
  }
  const others = devices.filter(({ identifier }) => identifier !== its)
  const drawn = Object.entries(headings).flatMap(([heading, title]) => {
    const forProfile = own.flatMap((one) => {
      const Control = one.heading === heading && Object.hasOwn(controls, one.key) && Object.hasOwn(ownTitles, one.key) ? controls[one.key]! : null
      if (!Control) return []
      const keepers = settings.keepers(others.map(({ identifier }) => identifier), profile.id, one.key)
      return [
        <div key={one.key} class="setting">
          <Control values={values} layout={layout} choose={choose} />
          <Reach
            setting={one}
            keepers={others.filter(({ identifier }) => keepers.includes(identifier))}
            turn={(isKept) =>
              make(
                forDevice(() => chosenAs(text(ownTitles[one.key]!), text(isKept ? 'site_device_own' : 'site_device_shared'))),
                (now) => (isKept ? now.keepOwn(its, profile.id, [one.key]) : now.follow(its, profile.id, [one.key])),
              )
            }
          />
        </div>,
      ]
    })
    const ofDevice = settings.settings(its).flatMap((one) => {
      const offer = one.heading === heading ? offerOf(one, level) : null
      if (!offer) return []
      const notes = [hasName(offer) ? null : text('site_device_unknown'), standingOf(one.standing)].filter((note) => note !== null)
      return [
        <div key={one.key} class="setting">
          <Choices
            {...offer}
            choose={(choice) => {
              if (choice === offer.current) return
              const name = offer.choices.find(({ value }) => value === choice)!.name
              make(forDevice(() => chosenAs(offer.title, name)), (now) => now.set(its, one.key, offer.valueOf(choice)))
            }}
          />
          {notes.length > 0 && <p class="reach standing">{notes.join(' · ')}</p>}
        </div>,
      ]
    })
    const isApp = heading === 'app' && card.appVersion !== null
    if (forProfile.length + ofDevice.length === 0 && !isApp) return []
    return [{ heading, title: text(title), lines: [...forProfile, ...ofDevice], isApp }]
  })
  const waiting = settings.waiting(its)
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      <div class="card">
        <h2 class="question name">{device.name}</h2>
        {card.model && <small class="name">{card.model}</small>}
        <small>{waiting > 0 ? plural('site_device_waiting_about', waiting) : text('site_device_about')}</small>
      </div>
      {settings.isOfChild && <p class="hint">{text('site_device_child')}</p>}
      {overlay.profiles.length > 1 && (
        <>
          <p class="hint" id="device-profile">
            {text('site_device_profile')}
          </p>
          <div class="segments" role="group" aria-labelledby="device-profile">
            {overlay.profiles.map(({ id, name }) => (
              <button key={id} type="button" class="name" aria-pressed={id === profile.id} onClick={() => setProfile(id)}>
                {name}
              </button>
            ))}
          </div>
        </>
      )}
      <Jumps
        to={drawn.map(({ heading, title }) => ({
          key: heading,
          title,
          go: () => {
            const its = sections.current?.querySelector<HTMLElement>(`#device-${heading}`)
            its?.scrollIntoView()
            its?.focus({ preventScroll: true })
          },
        }))}
      />
      <div ref={sections}>
        {drawn.map(({ heading, title, lines, isApp }) => (
          <section key={heading} aria-labelledby={`device-${heading}`}>
            <h2 id={`device-${heading}`} tabIndex={-1}>
              {title}
            </h2>
            <fieldset disabled={settings.isOfChild} aria-labelledby={`device-${heading}`}>
              {lines}
            </fieldset>
            {isApp && (
              <div class="row">
                <span>
                  <b>{text('settings_version')}</b>
                  <small class="name">{card.appVersion}</small>
                </span>
              </div>
            )}
          </section>
        ))}
      </div>
      <ToldLast told={told} takeBack={takeBack} forget={forget} />
    </>
  )
}

/** Whether a setting of the profile is the same on all its devices or of this one alone, and the way from one to the other: its value stays what it is. */
function Reach({ setting, keepers, turn }: { setting: OwnSetting; keepers: OtherDevice[]; turn(isKept: boolean): void }) {
  const { key, isOwn, isUnknown, isSharedUnknown, standing } = setting
  const way = text(isOwn ? 'site_device_follow' : 'site_device_keep')
  const isStuck = !isOwn && isSharedUnknown
  const notes = [
    text(isOwn ? 'site_device_own' : 'site_device_shared'),
    isUnknown ? text('site_device_unknown') : null,
    standingOf(standing),
    keepers.length > 0 ? text('site_device_keepers', keepers.map(({ name }) => name).join(', ')) : null,
  ].filter((note) => note !== null)
  return (
    <div class="reach">
      <p id={`reach-${key}`} class={standing === 'settled' ? undefined : 'standing'}>
        {notes.join(' · ')}
      </p>
      {!isStuck && (
        <button type="button" aria-label={`${way} · ${text(ownTitles[key]!)}`} aria-describedby={`reach-${key}`} onClick={() => turn(!isOwn)}>
          {way}
        </button>
      )}
    </div>
  )
}

/** How the lists are shown there; what nobody chose is as the app has it. */
function layoutOf(own: OwnSetting[]): Layout {
  const usual = emptyOverlay().layoutOf('')
  const value = (key: string) => own.find((one) => one.key === key)?.value ?? null
  const chosen = (key: string) => (value(key) as string | null) ?? null
  const isOn = (key: string, otherwise: boolean) => (value(key) === null ? otherwise : value(key) === 1)
  return new Layout(
    chosen('ranking') ?? usual.ranking ?? null,
    chosen('group_mode') ?? usual.groupMode ?? null,
    isOn('group_variants', usual.groupsVariants),
    isOn('simple_names', usual.simplifiesNames),
    isOn('show_numbers', usual.showsNumbers),
  )
}
