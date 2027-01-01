import { useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import type { Identifier } from '../crypto/identifier.ts'
import { Chevron } from '../icons.tsx'
import { language, plural, text } from '../language.ts'
import { WithProfile } from '../list/with-profile.tsx'
import { deviceAddress } from '../navigation.ts'
import { HeldBack } from '../profiles/held-back.tsx'
import { isShut } from '../profiles/lock.ts'
import { nameOfProfile } from '../profiles/profile-detail.ts'
import type { KnownProfile } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import { ChangesTold } from './changes-told.tsx'
import { copyHeadings, countOf, editOf, planOf, sectionsOf, type Plan } from './copy.ts'
import { useEdits, WithDevice, type OneDevice } from './one-device.tsx'

/** The settings of one device, brought to others: where to, and what of them. */
export const CopyScreen = () => (
  <WithDevice>
    {(its) => (
      <WithProfile overlay={its.overlay} none={text('site_profiles_none')}>
        {(opened) => <CopyOne key={`${its.device.identifier} ${opened.id}`} {...its} opened={opened} />}
      </WithProfile>
    )}
  </WithDevice>
)

/** What goes by the hardware is not meant for another model, unless the user says so. */
const ofModel: ReadonlySet<string> = new Set(['picture', 'remote'])
/** What is brought only when the user says so. */
const onDemand: ReadonlySet<string> = new Set(['previews'])
type Copied = { device: Identifier; count: number; fields: string[] }[]

function CopyOne({ overlay, devices, isMissing, read, makeOn, device, opened }: OneDevice & { opened: KnownProfile }) {
  const { settings, make, told, takeBack } = useEdits({ overlay, makeOn, opened: opened.id, profile: opened.id, changed: 'site_copy_changed' })
  const [ticked, tick] = useState<Identifier[]>([])
  /** What the user said of a heading, over what is proposed. */
  const [said, say] = useState<Record<string, boolean>>({})
  /** The plan that is shown: it is what is done, or nothing is. */
  const [drawn, draw] = useState<Plan | null>(null)
  const [copied, setCopied] = useState<Copied>([])
  const result = useRef<HTMLDivElement>(null)
  useLayoutEffect(() => {
    // It is above what was pressed.
    result.current?.focus()
  }, [told])
  const its = device.identifier
  const card = settings.card(its)
  const others = devices.filter(({ identifier }) => identifier !== its)
  const able = others.filter(({ identifier }) => settings.card(identifier))
  const unable = others.filter((one) => !able.includes(one))
  const isSameModel = (one: Identifier) => card?.model != null && settings.card(one)?.model === card.model
  // One may leave the vault meanwhile.
  const chosen = able.map(({ identifier }) => identifier).filter((one) => ticked.includes(one))
  const areSame = chosen.every(isSameModel)
  const isTicked = (heading: string) => said[heading] ?? (!onDemand.has(heading) && (!ofModel.has(heading) || areSame))
  const planFor = (now: typeof settings, state: typeof overlay, isIn: (heading: string) => boolean) => planOf({ settings: now, overlay: state, delivered: read.delivered, profile: opened.id, isClosed: (id) => isShut(state, id) }, its, chosen, isIn)
  const closed = overlay.profiles.filter(({ id }) => isShut(overlay, id))
  /** Of every heading, ticked or not: each says how much it would change. */
  const whole = useMemo(() => planFor(settings, overlay, () => true), [settings, overlay, read, chosen.join(), closed.map(({ id }) => id).join(), language.value])
  const plan = whole.map(({ device, sections }) => ({ device, sections: sections.filter(([heading]) => heading in copyHeadings && isTicked(heading)) }))
  if (!card) return <p class="hint">{text('site_device_old_about')}</p>

  const known = sectionsOf(settings, its)
  const sections = Object.entries(copyHeadings).filter(([heading]) => known.has(heading))
  const count = countOf(plan)
  const nameOf = (one: Identifier) => devices.find(({ identifier }) => identifier === one)?.name ?? ''
  const about = (heading: string): string | null => {
    if (chosen.length === 0) return null
    if (ofModel.has(heading) && !areSame) return text(isTicked(heading) ? 'site_copy_other_model_kept' : 'site_copy_other_model')
    const its = whole.map(({ sections }) => ({ device: null, sections: sections.filter(([one]) => one === heading) }))
    const changes = its.flatMap(({ sections }) => sections).reduce((sum, [, { changes }]) => sum + changes.length, 0)
    return changes === 0 ? text('site_copy_same') : plural('site_change_count', changes)
  }
  const copy = async (agreed: Plan) => {
    draw(null)
    const isDone = await make(
      () => text('site_copy_done', device.name),
      // Read again, with what is there now.
      (now, _, state) => editOf(planFor(now, state, (heading) => heading in copyHeadings && isTicked(heading)), agreed),
    )
    if (!isDone) return
    setCopied(agreed.map(({ device, sections }) => ({ device, count: countOf([{ device, sections }]), fields: sections.flatMap(([, { edit }]) => edit.changes.flatMap((change) => ('field' in change ? [change.field] : []))) })))
  }
  const isIdle = settings.isHeld || chosen.length === 0 || (count === 0 && !hasLeft(plan))
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      <p class="hint">{text('site_copy_from', device.name)}</p>
      {settings.isHeld && <HeldBack why="site_device_child" />}
      <div role="status">
        {told && (
          <div ref={result} class="card" tabIndex={-1}>
            <p>{told.words()}</p>
            {told.undo && (
              <button type="button" class="secondary" onClick={() => void takeBack()}>
                {text('organize_undo_action')}
              </button>
            )}
          </div>
        )}
      </div>
      {told?.undo && <Results copied={copied} nameOf={nameOf} answersOf={(one, fields) => settings.answers(one, fields)} />}
      <h2 id="copy-where">{text('site_copy_where')}</h2>
      {able.length === 0 ? (
        <p class="hint">{text('site_copy_nowhere')}</p>
      ) : (
        <fieldset class="ticks" disabled={settings.isHeld} aria-labelledby="copy-where">
          {able.map(({ identifier, name }) => (
            <Tick
              key={identifier}
              name={name}
              about={[settings.card(identifier)!.model, isSameModel(identifier) ? text('site_copy_same_model') : null].filter(Boolean).join(' · ')}
              isTicked={chosen.includes(identifier)}
              tick={(isOn) => tick((before) => (isOn ? [...before, identifier] : before.filter((one) => one !== identifier)))}
            />
          ))}
        </fieldset>
      )}
      {unable.length > 0 && <p class="hint">{text('site_copy_not_offered', unable.map(({ name }) => name).join(', '))}</p>}
      {able.length > 0 && (
        <>
          <h2 id="copy-what">{text('site_copy_what')}</h2>
          <fieldset class="ticks" disabled={settings.isHeld} aria-labelledby="copy-what">
            {sections.map(([heading, title]) => (
              <Tick key={heading} name={text(title)} about={about(heading)} isTicked={isTicked(heading)} tick={(isOn) => say((before) => ({ ...before, [heading]: isOn }))} />
            ))}
          </fieldset>
          <p class="hint">{text('site_copy_never')}</p>
          {closed.length > 0 && <p class="hint">{text('site_copy_closed', closed.map(nameOfProfile).join(', '))}</p>}
          <button type="button" class="primary next" aria-disabled={isIdle || undefined} onClick={() => !isIdle && draw(plan)}>
            {chosen.length === 0 ? text('site_copy_choose') : count > 0 ? plural('site_copy_see', count) : text(isIdle ? 'site_copy_nothing' : 'site_copy_see_left')}
          </button>
        </>
      )}
      {drawn && (
        <Sheet title={text('site_copy_changes')} close={() => draw(null)}>
          {drawn.map((one) => (
            <OfOne key={one.device} plan={one} name={nameOf(one.device)} />
          ))}
          {countOf(drawn) > 0 && (
            <button type="button" class="primary next" onClick={() => void copy(drawn)}>
              {text('site_copy_do')}
            </button>
          )}
        </Sheet>
      )}
    </>
  )
}

const hasLeft = (plan: Plan) => plan.some(({ sections }) => sections.some(([, { left }]) => left.length > 0))

type TickShown = { name: string; about: string | null; isTicked: boolean; tick(isOn: boolean): void }
const Tick = ({ name, about, isTicked, tick }: TickShown) => (
  <label>
    <input type="checkbox" checked={isTicked} onChange={({ currentTarget }) => tick(currentTarget.checked)} />
    <span>
      <b class="name">{name}</b>
      {about && <small>{about}</small>}
    </span>
  </label>
)

/** All that one device would have instead, heading by heading, then what it would not get. */
function OfOne({ plan: { sections }, name }: { plan: Plan[number]; name: string }) {
  const count = sections.reduce((sum, [, { changes }]) => sum + changes.length, 0)
  const left = (why: 'unable' | 'unknown') => sections.flatMap(([, { left }]) => left.filter((one) => one.why === why).map(({ name }) => name))
  const [unable, unknown] = [left('unable'), left('unknown')]
  return (
    <section class="copied">
      <h3 class="name">{name}</h3>
      <p class="about">{count === 0 ? text('site_copy_nothing') : plural('site_change_count', count)}</p>
      {Object.entries(copyHeadings).map(([heading, title]) => {
        const { changes, isLocking } = sections.find(([one]) => one === heading)?.[1] ?? { changes: [] }
        return (
          changes.length > 0 && (
            <div key={heading}>
              <h4>{text(title)}</h4>
              {isLocking && <p class="wrong">{text('site_remote_locked')}</p>}
              <ChangesTold changes={changes} />
            </div>
          )
        )
      })}
      {unable.length > 0 && <p class="about">{text('site_copy_unable', unable.join(', '))}</p>}
      {unknown.length > 0 && <p class="about">{text('site_copy_unknown', unknown.join(', '))}</p>}
    </section>
  )
}

/** What became of the last copy on each device, as it answers. */
const Results = ({ copied, nameOf, answersOf }: { copied: Copied; nameOf(one: Identifier): string; answersOf(one: Identifier, fields: string[]): { waiting: number; refused: number } }) => (
  <ul class="found">
    {copied.map(({ device, count, fields }) => {
      const { waiting, refused } = answersOf(device, fields)
      const its = [waiting > 0 ? plural('site_copy_waiting', waiting) : null, refused > 0 ? plural('site_copy_refused', refused) : null].filter((one) => one !== null)
      return (
        <li key={device}>
          <a class="row" href={deviceAddress(device)}>
            <span>
              <b class="name">{nameOf(device)}</b>
              <small>{[count === 0 ? text('site_copy_same') : plural('site_change_count', count), ...(count > 0 && its.length === 0 ? [text('site_device_applied')] : its)].join(' · ')}</small>
            </span>
            <Chevron />
          </a>
        </li>
      )
    })}
  </ul>
)

