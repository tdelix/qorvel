import { useMemo, useRef, useState } from 'preact/hooks'
import { Lock } from '../icons.tsx'
import { showWhole } from '../jumps.tsx'
import { plural, text } from '../language.ts'
import { ToldLast } from '../list/told.tsx'
import { WithProfile } from '../list/with-profile.tsx'
import { HeldBack } from '../profiles/held-back.tsx'
import { differencesOf, leadsToLists, ownAction, presses, readRemote, withAction, type Press, type Refusal } from '../remote.ts'
import { chosenAs } from '../settings/controls.tsx'
import { Remote, remoteScreens, type KnownProfile, type RemoteSetting } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import { ChangesTold } from './changes-told.tsx'
import { askedOf, standingOf, useEdits, WithDevice, type OneDevice } from './one-device.tsx'
import { actionName, doesName, keyColours, keyName, noteOf, otherKeys, pressName, pressTitle, screenName, setName, usualKeys } from './remote-names.ts'

/** What each key of the remote of one device does, one screen of the TV at a time. */
export const RemoteScreen = () => (
  <WithDevice>
    {(its) => (
      <WithProfile overlay={its.overlay} none={text('site_profiles_none')}>
        {(opened) => <OfRemote key={`${its.device.identifier} ${opened.id}`} {...its} opened={opened} />}
      </WithProfile>
    )}
  </WithDevice>
)

/** Every screen first, for a key that is free on a screen does what it does there. */
const screens = [{ id: null, isThere: true }, ...remoteScreens().map(({ id, isThere }) => ({ id, isThere }))]
const isThere = (context: string | null) => screens.some((one) => one.id === context && one.isThere)

type Opened = { sheet: 'press'; press: Press } | { sheet: 'key'; key: number } | { sheet: 'locked'; press: Press; from: string | null; to: string | null } | { sheet: 'add' | 'reset' }

function OfRemote({ overlay, isMissing, makeOn, device, opened }: OneDevice & { opened: KnownProfile }) {
  const { settings: all, make, ...last } = useEdits({ overlay, makeOn, opened: opened.id, profile: opened.id })
  const [context, setContext] = useState<string | null>('live')
  const [added, add] = useState<number[]>([])
  const [asked, ask] = useState<Opened | null>(null)
  const its = device.identifier
  const remote = all.remote(its)
  const settings = remote?.settings ?? null
  const shown = useMemo(() => new Remote(settings ?? []), [settings])
  if (!remote) return <p class="hint">{text('site_device_old_about')}</p>

  const close = () => ask(null)
  const choose = (press: Press, action: string | null) => {
    const from = ownAction(settings!, press)
    if (action === from) return close()
    if (!leadsToLists(withAction(settings!, press, action))) return ask({ sheet: 'locked', press, from, to: action })
    setKey(press, from, action)
  }
  const setKey = (press: Press, from: string | null, action: string | null) => {
    close()
    void make(askedOf(device, () => chosenAs(pressTitle(press), action === null ? text('site_device_original') : actionName(action, false, press.context))), (now) => now.setKey(its, press, from, action))
  }
  const keys = [...new Set([...usualKeys, ...(settings ?? []).map(({ key }) => key).sort((one, other) => one - other), ...added])]
  const cell = (press: Press) => <Cell key={press.gesture} remote={shown} settings={settings ?? []} press={press} open={() => ask({ sheet: 'press', press })} />
  const standing = standingOf(remote.standing)
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      <div class="card">
        <b class="name">{device.name}</b>
        {settings && <small>{settings.length === 0 ? text('site_device_original') : plural('site_remote_set', settings.length)}</small>}
        {standing && <small class="standing">{standing}</small>}
        <small>{text('site_device_about')}</small>
      </div>
      {all.isHeld && <HeldBack why="site_device_child" />}
      {settings ? (
        <>
          <div class="jumps screens" role="group" aria-label={text('site_remote_screen')} onFocusIn={showWhole}>
            {screens.map(({ id }) => (
              <button key={id} type="button" aria-pressed={id === context} onClick={() => setContext(id)}>
                {screenName(id)}
              </button>
            ))}
          </div>
          <Note text={context === null ? text('settings_remote_everywhere_about') : isThere(context) ? null : text('settings_remote_later')} />
          <fieldset disabled={all.isHeld} aria-label={screenName(context)}>
            <div class="remote heads" aria-hidden="true">
              <span />
              {presses.map((gesture) => (
                <span key={gesture}>{pressName(gesture)}</span>
              ))}
            </div>
            <ul class="found">
              {keys.map((key) => (
                <li key={key} class="remote">
                  <button type="button" class="key" aria-label={text('site_remote_everywhere', keyName(key))} onClick={() => ask({ sheet: 'key', key })}>
                    {Object.hasOwn(keyColours, key) && <i style={{ background: keyColours[key] }} />}
                    <span>{keyName(key)}</span>
                  </button>
                  {presses.map((gesture) => cell({ context, key, gesture }))}
                </li>
              ))}
            </ul>
            <p class="hint legend" aria-hidden="true">
              <span class="press set">{text('site_remote_own')}</span>
              <span class="press">{text('site_device_original')}</span>
              <span class="press">
                <Lock />
                {text('site_remote_kept')}
              </span>
            </p>
            <button type="button" class="secondary" onClick={() => ask({ sheet: 'add' })}>
              {text('site_remote_add')}
            </button>
          </fieldset>
        </>
      ) : (
        <p class="hint">{text('site_remote_other_version')}</p>
      )}
      <FromFile
        settings={settings}
        isHeld={all.isHeld}
        send={(file) => void make(askedOf(device, () => text('site_remote_file_sent')), (now) => now.setRemote(its, settings, file))}
      />
      <fieldset disabled={all.isHeld} aria-label={text('settings_remote_reset')}>
        <button type="button" class="secondary next" aria-disabled={settings?.length === 0 || undefined} onClick={() => settings?.length !== 0 && ask({ sheet: 'reset' })}>
          {text('settings_remote_reset')}
        </button>
        <p class="hint">{text('settings_remote_reset_about')}</p>
      </fieldset>
      {settings && asked?.sheet === 'press' && <PressSheet settings={settings} press={asked.press} choose={(action) => choose(asked.press, action)} close={close} />}
      {settings && asked?.sheet === 'key' && <KeySheet remote={shown} settings={settings} its={asked.key} open={(press) => ask({ sheet: 'press', press })} close={close} />}
      {asked?.sheet === 'locked' && (
        <Sheet key="locked" title={text('site_remote_locked_ask')} close={close} isCareful>
          <p class="about">{text('site_remote_locked')}</p>
          <button type="button" class="primary next" onClick={() => setKey(asked.press, asked.from, asked.to)}>
            {text('site_remote_locked_confirm')}
          </button>
        </Sheet>
      )}
      {asked?.sheet === 'add' && (
        <Sheet title={text('site_remote_add')} close={close}>
          <p class="about">{text('site_remote_add_about')}</p>
          <div class="menu">
            {otherKeys
              .filter((key) => !keys.includes(key))
              .map((key) => (
                <button
                  key={key}
                  type="button"
                  onClick={() => {
                    add([...added, key])
                    ask({ sheet: 'key', key })
                  }}
                >
                  {keyName(key)}
                </button>
              ))}
          </div>
        </Sheet>
      )}
      {asked?.sheet === 'reset' && (
        <Sheet title={text('settings_remote_reset_ask')} close={close} isCareful>
          <p class="about">{text('settings_remote_reset_ask_message')}</p>
          <button
            type="button"
            class="primary next"
            onClick={() => {
              close()
              void make(askedOf(device, () => text('settings_remote_reset')), (now) => now.resetRemote(its, settings))
            }}
          >
            {text('settings_remote_reset_confirm')}
          </button>
        </Sheet>
      )}
      <ToldLast {...last} />
    </>
  )
}

const Note = ({ text }: { text: string | null }) => text && <p class="hint">{text}</p>

type CellShown = { remote: Remote; settings: RemoteSetting[]; press: Press; open(): void }

/** What a press does on the screen that is shown; marked when it was set there, or when it keeps its role. */
function Cell({ remote, settings, press, open }: CellShown) {
  const { isProtected } = remote.cell(press.context, press.key, press.gesture)
  const isOwn = !isProtected && ownAction(settings, press) !== null
  const shown = doesName(remote, press, true)
  // With what is seen, for whoever says it aloud; the sheet has the name in full.
  const does = text('gesture_help_spoken', keyName(press.key), pressName(press.gesture), shown ?? text('settings_remote_free'))
  const mark = isOwn ? text('site_remote_own') : isProtected ? text('site_remote_kept') : null
  return (
    <button type="button" class={isOwn ? 'press set' : 'press'} aria-haspopup="dialog" aria-label={mark ? `${does}, ${mark}` : does} onClick={open}>
      {isProtected && <Lock />}
      <span>{shown ?? '—'}</span>
    </button>
  )
}

function PressSheet({ settings, press, choose, close }: { settings: RemoteSetting[]; press: Press; choose(action: string | null): void; close(): void }) {
  const { choices } = new Remote(settings).cell(press.context, press.key, press.gesture)
  const own = ownAction(settings, press)
  const note = noteOf(settings, press, isThere(press.context))
  return (
    // Another one than that of the key, which it may come after.
    <Sheet key="press" title={pressTitle(press)} close={close}>
      {note && <p class="about">{note}</p>}
      {choices.length > 0 && (
        <div class="menu">
          {choices
            .map((action) => action ?? null)
            .map((action) => (
              <button key={action} type="button" aria-pressed={action === own} onClick={() => choose(action)}>
                {setName(settings, press, action)}
              </button>
            ))}
        </div>
      )}
    </Sheet>
  )
}

/** One key on every screen, for one way to press it. */
function KeySheet({ remote, settings, its, open, close }: { remote: Remote; settings: RemoteSetting[]; its: number; open(press: Press): void; close(): void }) {
  const [gesture, setGesture] = useState<Press['gesture']>('SHORT')
  return (
    <Sheet key="key" title={keyName(its)} close={close}>
      <div class="segments" role="group" aria-label={keyName(its)}>
        {presses.map((one) => (
          <button key={one} type="button" aria-pressed={one === gesture} onClick={() => setGesture(one)}>
            {pressName(one)}
          </button>
        ))}
      </div>
      <div class="menu">
        {screens.map(({ id }) => {
          const press = { context: id, key: its, gesture }
          const { isProtected } = remote.cell(id, its, gesture)
          const mark = isProtected ? text('site_remote_kept') : ownAction(settings, press) !== null ? text('site_remote_own') : null
          return (
            <button key={id} type="button" onClick={() => open(press)}>
              {screenName(id)}
              <small>{[doesName(remote, press) ?? text('settings_remote_free'), mark].filter(Boolean).join(' · ')}</small>
            </button>
          )
        })}
      </div>
    </Sheet>
  )
}

type Chosen = { settings: RemoteSetting[]; leftOut: RemoteSetting[] }

/** The buttons of a file: what they change is told before they are sent, and nothing is sent of a file that a device would refuse. */
function FromFile({ settings, isHeld, send }: { settings: RemoteSetting[] | null; isHeld: boolean; send(file: RemoteSetting[]): void }) {
  const chooser = useRef<HTMLInputElement>(null)
  const [wrong, setWrong] = useState<Refusal | 'same' | null>(null)
  const [chosen, setChosen] = useState<Chosen | null>(null)
  const read = async (file: File) => {
    setWrong(null)
    let its
    try {
      // Read in part, a longer one is refused as well, and at once.
      its = readRemote(await file.slice(0, longest).text(), 'chosen')
    } catch {
      // It went away meanwhile.
      its = { refused: { why: 'unreadable' } } as const
    }
    if ('refused' in its) return setWrong(its.refused)
    if (settings && differencesOf(settings, its.settings).length === 0) return setWrong('same')
    setChosen(its)
  }
  const changes = chosen ? differencesOf(settings ?? [], chosen.settings) : []
  return (
    <fieldset disabled={isHeld} aria-label={text('settings_remote_import')}>
      <input
        ref={chooser}
        type="file"
        hidden
        onChange={({ currentTarget }) => {
          const file = currentTarget.files?.[0]
          // The same one may be chosen again, once changed.
          currentTarget.value = ''
          if (file) void read(file)
        }}
      />
      <button type="button" class="secondary next" onClick={() => chooser.current!.click()}>
        {text('settings_remote_import')}
      </button>
      <p class="hint">{text('site_remote_file_about')}</p>
      <p class="wrong" role="alert">
        {wrong && (wrong === 'same' ? text('site_remote_file_same') : `${text('settings_remote_import_not')}. ${refusalOf(wrong)}`)}
      </p>
      {chosen && (
        <Sheet title={text('settings_remote_import_ask')} close={() => setChosen(null)}>
          <p class="about">{text('settings_remote_import_ask_message')}</p>
          {chosen.leftOut.length > 0 && <p class="about">{text('remote_restore_dropped', chosen.leftOut.map((one) => pressTitle(one as Press)).join(', '))}</p>}
          {!settings && <p class="about">{text('site_remote_file_over')}</p>}
          {!leadsToLists(chosen.settings) && <p class="wrong">{text('site_remote_locked')}</p>}
          {changes.length > 0 && <h3>{plural('site_change_count', changes.length)}</h3>}
          <ChangesTold
            changes={changes.map(({ press, before, after }) => ({
              key: pressTitle(press),
              name: pressTitle(press),
              before: settings ? setName(settings, press, before) : text('site_device_unknown'),
              after: setName(chosen.settings, press, after),
            }))}
          />
          <button
            type="button"
            class="primary next"
            onClick={() => {
              setChosen(null)
              send(chosen.settings)
            }}
          >
            {text('settings_remote_import_confirm')}
          </button>
        </Sheet>
      )}
    </fieldset>
  )
}

/** A little more than a device takes. */
const longest = 65 * 1024

function refusalOf(refusal: Refusal): string {
  switch (refusal.why) {
    case 'unreadable':
      return text('settings_remote_import_unreadable')
    case 'long':
      return text('site_remote_file_long')
    case 'format':
      return text('settings_remote_import_format', refusal.format)
    case 'name':
      return text('settings_remote_import_name', refusal.name)
    case 'twice':
      return text('settings_remote_import_duplicate', ...(namesOf(refusal.setting) as [string, string, string]))
    case 'kept':
      return text('settings_remote_import_protected', namesOf(refusal.setting).join(' · '))
  }
}

const namesOf = ({ context = null, key, gesture }: RemoteSetting) => [keyName(key), screenName(context), pressName(gesture as Press['gesture'])]
