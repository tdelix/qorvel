import type { ComponentChildren } from 'preact'
import { useCallback, useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { Chevron } from '../icons.tsx'
import { language, text } from '../language.ts'
import type { KnownProfile, Overlay, ShownGroup, Source } from '../shared/shared.mjs'
import { ChannelList, goOnFrom, goTo, showStart, titleOf } from './channel-list.tsx'
import { effectiveList, rankings, type ListedSource, type Ranking, type SourceState } from './effective-list.ts'
import type { Drags } from './drag.ts'
import { entriesOf, isMade, isOfChild, type Asked, type Entry, type MenuOf } from './item-menu.ts'
import { ItemSheet } from './item-sheet.tsx'
import { neighboursOf, type Moving } from './move.ts'
import { MoveBar } from './move-bar.tsx'
import { NameSheet, newGroup, rename, type NameQuestion } from './name-sheet.tsx'
import { keepProfile, keepRanking, profileToOpen, rankingHere } from './profile-choice.ts'
import { ToldLast, useGestures, type Act } from './told.tsx'

type Listed = {
  overlay: Overlay
  read: { sources: ListedSource[]; delivered: Source[] }
  /** Whether something that the other devices wrote is known not to be here. */
  isMissing: boolean
  /** Makes what was chosen in the menu of a channel or of a group. Without it, nothing has a menu. */
  act?: Act
}

/** The list of the profile that is open in this browser, and which one to open when nobody said. */
export function ListScreen(listed: Listed) {
  const { profiles } = listed.overlay
  const [opened, setOpened] = useState(() => profileToOpen(profiles)?.id ?? null)
  const [isAsked, ask] = useState(false)
  // What was pressed is gone: the focus goes on from what took its place. The site gives it to the title of a screen that opens.
  const [isPressed, press] = useState(false)
  // It may be gone since, or there may be one now.
  const profile = profiles.find(({ id }) => id === opened) ?? profileToOpen(profiles)
  const change = () => {
    press(true)
    ask(true)
  }
  if (profiles.length === 0) return <p class="hint">{text('list_empty')}</p>
  if (!profile || isAsked) {
    return (
      <WhichProfile
        profiles={profiles}
        current={profile?.id ?? null}
        takesFocus={isPressed}
        choose={(id) => {
          keepProfile(id)
          setOpened(id)
          press(true)
          ask(false)
        }}
      />
    )
  }
  return <ProfileList key={profile.id} {...listed} profile={profile} takesFocus={isPressed} change={profiles.length > 1 ? change : null} />
}

function WhichProfile({ profiles, current, takesFocus, choose }: { profiles: KnownProfile[]; current: string | null; takesFocus: boolean; choose(id: string): void }) {
  const title = useRef<HTMLHeadingElement>(null)
  useLayoutEffect(() => {
    if (takesFocus) title.current?.focus()
  }, [])
  return (
    <>
      <h2 ref={title} class="question" tabIndex={-1}>
        {text('site_profile_ask')}
      </h2>
      <div class="menu">
        {profiles.map(({ id, name }) => (
          <button key={id} type="button" aria-pressed={id === current} onClick={() => choose(id)}>
            {name}
          </button>
        ))}
      </div>
    </>
  )
}

function ProfileList({ overlay, read, isMissing, act, profile, takesFocus, change }: Listed & { profile: KnownProfile; takesFocus: boolean; change: (() => void) | null }) {
  const changing = useRef<HTMLButtonElement>(null)
  useLayoutEffect(() => {
    if (takesFocus) changing.current?.focus()
  }, [])
  const list = useMemo(() => effectiveList(overlay, profile.id, read), [overlay, profile.id, read])
  const [chosen, chooseRanking] = useState(() => rankingHere(profile.id))
  const ranking = chosen ?? list.ranking
  const groups = useMemo(() => list.groupsBy(ranking), [list, ranking])
  const isChild = useMemo(() => isOfChild(overlay, profile.id), [overlay, profile.id])
  const { told, make, takeBack, forget } = useGestures(act, isChild)
  const [asked, ask] = useState<{ group: string; channel?: string } | null>(null)
  const [naming, name] = useState<{ does: 'newGroup' | 'rename'; of: MenuOf; question: NameQuestion } | null>(null)
  const [moving, move] = useState<{ from: Moving; to: Moving; of: MenuOf; isSaving: boolean } | null>(null)
  const open = useCallback(({ group, channel }: MenuOf) => ask({ group: group.id, ...(channel && { channel: channel.id }) }), [])
  const menu = asked && of(asked, groups)
  /** Where the last gesture was made: a group and a line of it, by their places, as what was there may be gone. */
  const place = useRef<{ group: number; line: number | null } | null>(null)
  const placeOfMenu = ({ group, channel }: MenuOf, among: ShownGroup[]) => {
    const at = among.findIndex(({ id }) => id === group.id)
    const line = channel ? among[at]?.channels.findIndex(({ id }) => id === channel.id) : undefined
    return at < 0 ? null : { group: at, line: line === undefined || line < 0 ? null : line }
  }
  const goOn = (isToShow = false) => place.current && goOnFrom(place.current.group, place.current.line, isToShow)
  const isMaking = useRef(false)
  useLayoutEffect(() => {
    // It went away while its menu was open: were it to come back, the menu would not.
    if (asked && !menu) ask(null)
    // What the focus was on went away with the gesture.
    if (isMaking.current && !moving && document.activeElement === document.body) goOn()
    isMaking.current = false
  }, [groups])
  const carryOut = (gesture: Asked) => {
    isMaking.current = true
    return make(gesture)
  }
  const choose = (entry: Entry, its: MenuOf) => {
    ask(null)
    place.current = placeOfMenu(its, groups)
    if (entry.does === 'newGroup' || entry.does === 'rename') {
      name({ does: entry.does, of: its, question: entry.does === 'newGroup' ? newGroup(its.channel, groups) : rename(its, overlay, read.delivered) })
    } else if (entry.does === 'move') {
      forget()
      const from = { groups, group: its.group.id, channel: its.channel?.id ?? null }
      move({ from, to: from, of: its, isSaving: false })
    } else void carryOut({ ...entry, of: its, profile: profile.id })
  }
  const drags: Drags = {
    drop: (its, between, to) => {
      place.current = placeOfMenu(its, to)
      return carryOut({ does: 'move', ...between, of: its, profile: profile.id })
    },
    hide: (its) => choose(its.channel ? { does: 'hideChannel' } : { does: 'hide', item: its.group.id }, its),
    canHide: ({ group, channel }) => channel !== undefined || isMade(group),
  }
  const left = useRef<MenuOf | null>(null)
  const leaveMove = () => {
    left.current = moving!.of
    move(null)
  }
  useLayoutEffect(() => {
    if (moving || !left.current) return
    place.current = placeOfMenu(left.current, groups) ?? place.current
    left.current = null
    goOn(true)
  }, [moving])
  const saveMove = async () => {
    if (!moving) return
    const { from, to, of: its } = moving
    if (from !== to && neighboursOf(from).after !== neighboursOf(to).after) {
      // The new order stays in sight until the list has it.
      move({ ...moving, isSaving: true })
      await carryOut({ does: 'move', ...neighboursOf(to), of: its, profile: profile.id })
    }
    leaveMove()
  }
  const others = list.sources.filter(({ state }) => state !== 'ready')
  return (
    <>
      {change && !moving && (
        <button ref={changing} type="button" class="row" onClick={change}>
          <span>
            <b>{profile.name}</b>
            <small>{text('remote_do_switch_profile')}</small>
          </span>
          <Chevron />
        </button>
      )}
      <div role="status">
        {isMissing && <p class="card">{text('vault_missing')}</p>}
        {others.map(({ id, name, state }) => state !== 'ready' && <Notice key={id} name={name} state={state} />)}
      </div>
      {moving ? (
        <>
          <Top>
            <MoveBar moving={moving.to} isSaving={moving.isSaving} move={(to) => move({ ...moving, to })} save={() => void saveMove()} cancel={leaveMove} />
          </Top>
          <ChannelList groups={moving.to.groups} showsNumbers={false} open={null} moved={moving.to} />
        </>
      ) : groups.length === 0 ? (
        others.length === 0 && <p class="hint">{text('list_empty')}</p>
      ) : (
        <>
          <Head
            groups={groups}
            ranking={ranking}
            rank={(next) => {
              keepRanking(profile.id, next)
              chooseRanking(next)
            }}
          />
          <ChannelList groups={groups} showsNumbers={list.showsNumbers} open={act ? open : null} drags={act ? drags : null} />
          {menu && (
            <ItemSheet
              of={menu}
              entries={entriesOf(menu, { groups, ranking, hidden: new Set(overlay.elementsOf(`hidden/${profile.id}`)), isChild })}
              choose={(entry) => choose(entry, menu)}
              close={() => ask(null)}
            />
          )}
        </>
      )}
      {naming && (
        <NameSheet
          question={naming.question}
          save={(given) => {
            name(null)
            void carryOut({ does: naming.does, name: given, of: naming.of, profile: profile.id })
          }}
          close={() => name(null)}
        />
      )}
      {act && (
        <ToldLast
          told={told}
          forget={forget}
          takeBack={() => {
            // Its button goes away under the focus.
            goOn()
            isMaking.current = true
            takeBack()
          }}
        />
      )}
    </>
  )
}

/** What a menu is of in the list as it is now: null when it is gone, or not in that group any more, and its menu with it. */
function of({ group, channel }: { group: string; channel?: string }, groups: ShownGroup[]): MenuOf | null {
  const its = groups.find(({ id }) => id === group)
  if (!its || channel === undefined) return its ? { group: its } : null
  const line = its.channels.find(({ id }) => id === channel)
  return line ? { group: its, channel: line } : null
}

const rankingNames = { country: 'list_rank_country', theme: 'list_rank_theme', country_theme: 'list_rank_country_theme' } as const satisfies Record<Ranking, string>

/** What stays at the top: how the list is ranked, and a way to each of its headings but those of the user's own groups, which come first. */
function Head({ groups, ranking, rank }: { groups: ShownGroup[]; ranking: Ranking; rank(ranking: Ranking): void }) {
  const jumps = useRef<HTMLDivElement>(null)
  const titles = useMemo(() => groups.map((group, index) => ({ index, title: titleOf(group), isOwn: (group.grouping ?? null) === null })).filter(({ isOwn }) => !isOwn), [groups, language.value])
  const drawn = useRef(ranking)
  // Another ranking has other headings: from the first one.
  useLayoutEffect(() => {
    if (drawn.current === ranking) return
    drawn.current = ranking
    if (jumps.current) jumps.current.scrollLeft = 0
    showStart()
  }, [ranking])
  return (
    <Top>
      <div class="segments" role="group" aria-label={text('site_list_rank')}>
        {rankings.map((name) => (
          <button key={name} type="button" aria-pressed={name === ranking} onClick={() => rank(name)}>
            {text(rankingNames[name])}
          </button>
        ))}
      </div>
      {titles.length > 0 && (
        <div ref={jumps} class="jumps" role="group" aria-label={text('site_list_jump')}>
          {titles.map(({ index, title }) => (
            <button key={index} type="button" onClick={() => goTo(index)}>
              {title}
            </button>
          ))}
        </div>
      )}
    </Top>
  )
}

/** What stays in sight while the list goes by. A heading that is gone to stops under it, and so does what takes the focus. */
function Top({ children }: { children: ComponentChildren }) {
  const area = useRef<HTMLDivElement>(null)
  useLayoutEffect(() => {
    const main = area.current?.closest('main')
    if (!main) return
    const fit = () => void (main.style.scrollPaddingTop = `${area.current?.offsetHeight ?? 0}px`)
    fit()
    const resized = new ResizeObserver(fit)
    resized.observe(area.current!)
    return () => {
      resized.disconnect()
      main.style.scrollPaddingTop = ''
    }
  }, [])
  return (
    <div ref={area} class="list-head">
      {children}
    </div>
  )
}

const Notice = ({ name, state }: { name: string; state: Exclude<SourceState, 'ready'> }) => (
  <div class="card">
    <b>{text(`site_source_${state}`, name)}</b>
    <small>{text(`site_source_${state}_how`)}</small>
  </div>
)
