import type { ComponentChildren } from 'preact'
import { useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import type { Identifier } from '../crypto/identifier.ts'
import { Chevron, More } from '../icons.tsx'
import { Jumps } from '../jumps.tsx'
import { plural, text } from '../language.ts'
import { ToldLast } from '../list/told.tsx'
import type { OtherDevice } from '../list/vault-list.tsx'
import { WithProfile } from '../list/with-profile.tsx'
import { deviceAddress, tellDevice } from '../navigation.ts'
import { HeldBack } from '../profiles/held-back.tsx'
import { isHeld, isShut } from '../profiles/lock.ts'
import { nameOfProfile } from '../profiles/profile-detail.ts'
import { Shut } from '../profiles/shut.tsx'
import { areOnPage, chosenAs, Choices, controls, Foot, type Chosen } from '../settings/controls.tsx'
import { emptyOverlay, Layout, type KnownProfile } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import { newsOf } from '../sync/last-news.ts'
import { chooseOn } from './device-gestures.ts'
import type { DeviceRemote, OwnSetting } from './device-settings.ts'
import { engineName, wholeLine } from './engine-choice.tsx'
import { LineOfEngines } from './engine-lines.tsx'
import { lastChange } from './last-change.ts'
import { isBrowser } from './members.ts'
import { hasName, levelName, offerOf } from './offers.ts'
import { askedOf, standingOf, useEdits, WithDevice, type OneDevice } from './one-device.tsx'
import { headings, ownTitles } from './own-titles.ts'
import { TakeOut } from './take-out.tsx'

/** One device of the vault, with what may be chosen for it, as if in front of it. */
export const Device = () => (
  <WithDevice>
    {(its) => (
      <>
        <Named name={its.device.name} />
        <WithProfile overlay={its.overlay} none={text('site_profiles_none')}>
          {(opened) => <OfDevice key={`${its.device.identifier} ${opened.id}`} {...its} opened={opened} />}
        </WithProfile>
        <TakeOut vault={its.vault} device={its.device.identifier} />
      </>
    )}
  </WithDevice>
)

/** Has the page be called as the device is, as long as it is there. */
function Named({ name }: { name: string }) {
  useLayoutEffect(() => {
    tellDevice(name)
    return () => tellDevice(null)
  }, [name])
  return null
}

function OfDevice({ overlay, devices, isMissing, lastNews, read, makeOn, device, opened }: OneDevice & { opened: KnownProfile }) {
  const [chosenProfile, setProfile] = useState(opened.id)
  // A child sees its own alone.
  const profile = (!isHeld(overlay, opened.id) && overlay.profiles.find(({ id }) => id === chosenProfile)) || opened
  const { settings, make, ...last } = useEdits({ overlay, makeOn, opened: opened.id, profile: profile.id })
  const sections = useRef<HTMLDivElement>(null)
  const its = device.identifier
  const changedAt = useMemo(() => lastChange(its, newsOf(lastNews, overlay)), [its, lastNews, overlay])
  const card = settings.card(its)
  const level = levelName(card?.renderLevel ?? null)

  const forDevice = (words: () => string) => askedOf(device, words)

  if (!card) {
    return (
      <>
        {changedAt && (
          <p class="hint">
            {changedAt}. {text('site_device_last_change_about')}
          </p>
        )}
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
        <OwnOne
          key={one.key}
          setting={one}
          keepers={others.filter(({ identifier }) => keepers.includes(identifier))}
          turn={(isKept) =>
            make(
              forDevice(() => chosenAs(text(ownTitles[one.key]!), text(isKept ? 'site_device_own' : 'site_device_shared'))),
              (now) => (isKept ? now.keepOwn(its, profile.id, [one.key]) : now.follow(its, profile.id, [one.key])),
            )
          }
        >
          <Control values={values} layout={layout} choose={choose} />
        </OwnOne>,
      ]
    })
    const remote = heading === 'remote' ? settings.remote(its) : null
    const ofRemote = remote ? [<RemoteLine key="remote" {...remote} device={its} />] : []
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
    const ofEngines =
      heading === 'picture' && settings.engineChoices(its).length > 0
        ? [
            <LineOfEngines
              key="engines"
              {...{ settings, overlay, delivered: read.delivered, profile: profile.id, device }}
              choose={(line, player, to) => make(forDevice(() => text('organize_engine_chosen', line.name, engineName(to))), (now) => now.setEngineOf(its, wholeLine(line), player.drawn, to))}
            />,
          ]
        : []
    const lines = [...forProfile, ...ofRemote, ...ofDevice, ...ofEngines]
    if (lines.length === 0) return []
    return [{ heading, title: text(title), lines }]
  })
  const waiting = settings.waiting(its)
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      <div class="card">
        {card.model && <b class="name">{card.model}</b>}
        {card.appVersion && (
          <small class="name">
            {text('settings_version')} {card.appVersion}
          </small>
        )}
        {changedAt && (
          <small>
            {changedAt}. {text('site_device_last_change_about')}
          </small>
        )}
        <small>{waiting > 0 ? plural('site_device_waiting_about', waiting) : text('site_device_about')}</small>
      </div>
      <a class="secondary" href={deviceAddress(its, 'copyDevice')}>
        {text('site_copy_to')}
      </a>
      {settings.isHeld && <HeldBack why="site_device_child" />}
      {overlay.profiles.length > 1 && !settings.isHeld && (
        <>
          <p class="hint" id="device-profile">
            {text('site_device_profile')}
          </p>
          <div class="segments" role="group" aria-labelledby="device-profile">
            {overlay.profiles.map(({ id, name }) => (
              <button key={id} type="button" class="name" aria-pressed={id === profile.id} onClick={() => setProfile(id)}>
                {nameOfProfile({ name })}
              </button>
            ))}
          </div>
        </>
      )}
      {isShut(overlay, profile.id) ? (
        <Shut profile={profile} />
      ) : (
        <>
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
            {drawn.map(({ heading, title, lines }) => (
              <section key={heading} aria-labelledby={`device-${heading}`}>
                <h2 id={`device-${heading}`} tabIndex={-1}>
                  {title}
                </h2>
                <fieldset disabled={settings.isHeld} aria-labelledby={`device-${heading}`}>
                  {lines}
                </fieldset>
              </section>
            ))}
          </div>
        </>
      )}
      <ToldLast {...last} />
    </>
  )
}

/** What the keys of its remote do has a page of its own. */
const RemoteLine = ({ settings, standing, device }: DeviceRemote & { device: Identifier }) => {
  const notes = [settings === null ? text('site_device_unknown') : null, standingOf(standing)].filter((note) => note !== null)
  return (
    <div class="setting">
      <a class="row" href={deviceAddress(device, 'remote')}>
        <span>
          <b>{text('settings_remote_title')}</b>
          <small>{settings && (settings.length === 0 ? text('site_device_original') : plural('site_remote_set', settings.length))}</small>
        </span>
        <Chevron />
      </a>
      {notes.length > 0 && <p class="reach standing">{notes.join(' · ')}</p>}
    </div>
  )
}

type Own = { setting: OwnSetting; keepers: OtherDevice[]; turn(isKept: boolean): void }

/** What is not as usual about it: that it follows the profile is told by its sheet alone. */
const unusual = ({ setting: { isOwn, isUnknown, standing }, keepers }: Own) =>
  [
    isOwn ? text('site_device_own') : null,
    isUnknown ? text('site_device_unknown') : null,
    standingOf(standing),
    keepers.length > 0 ? text('site_device_keepers', keepers.map(({ name }) => name).join(', ')) : null,
  ].filter((note) => note !== null)

/** A setting of the profile: its line opens a sheet, whose foot says whom the value is for; one that is chosen on the page itself has a button for that. */
function OwnOne({ children, ...own }: Own & { children: ComponentChildren }) {
  const [isAsked, setAsked] = useState(false)
  const { key, standing } = own.setting
  const title = text(ownTitles[key]!)
  const notes = unusual(own)
  const about = notes.length > 0 ? `notes-${key}` : undefined
  return (
    <div class="setting">
      <div class={areOnPage.has(key) ? 'beside' : undefined}>
        <Foot.Provider value={{ about, foot: (close) => <Reach {...own} close={close} /> }}>{children}</Foot.Provider>
        {areOnPage.has(key) && (
          <button type="button" class="more" aria-haspopup="dialog" aria-label={`${text('site_device_where')} · ${title}`} aria-describedby={about} onClick={() => setAsked(true)}>
            <More />
          </button>
        )}
      </div>
      {about && (
        <p id={about} class={`reach${standing === 'settled' ? '' : ' standing'}`}>
          {notes.join(' · ')}
        </p>
      )}
      {isAsked && (
        <Sheet title={title} close={() => setAsked(false)}>
          <Reach {...own} close={() => setAsked(false)} />
        </Sheet>
      )}
    </div>
  )
}

/** Whether a setting of the profile is the same on all its devices or of this one alone, and the way from one to the other: its value stays what it is. */
function Reach({ setting: { key, isOwn, isSharedUnknown }, turn, close }: Own & { close(): void }) {
  const way = text(isOwn ? 'site_device_follow' : 'site_device_keep')
  const isStuck = !isOwn && isSharedUnknown
  return (
    <section class="reach" aria-label={text('site_device_where')}>
      <p id={`reach-${key}`}>
        <b>{text(isOwn ? 'site_device_own' : 'site_device_shared')}</b>
        {!isStuck && <span>{text(isOwn ? 'site_device_follow_about' : 'site_device_keep_about')}</span>}
      </p>
      {!isStuck && (
        <button
          type="button"
          aria-label={`${way} · ${text(ownTitles[key]!)}`}
          aria-describedby={`reach-${key}`}
          onClick={() => {
            close()
            turn(!isOwn)
          }}
        >
          {way}
        </button>
      )}
    </section>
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
