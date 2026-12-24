import type { ComponentChildren } from 'preact'
import { useCallback, useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { Chevron } from '../icons.tsx'
import { language, text } from '../language.ts'
import { playlistName, type KnownProfile, type Overlay, type ShownChannel, type ShownGroup, type Source } from '../shared/shared.mjs'
import { ChannelList, goOnFrom, goTo, showStart, titleOf } from './channel-list.tsx'
import { effectiveList, rankings, type ListedSource, type Ranking, type SourceState } from './effective-list.ts'
import type { Drags } from './drag.ts'
import { entriesOf, isMade, isOfChild, type Asked, type Entry, type MenuOf } from './item-menu.ts'
import { ItemSheet } from './item-sheet.tsx'
import { idsOf, isAsItWas, movedTo, neighboursOf, together, type Moving } from './move.ts'
import { MoveBar } from './move-bar.tsx'
import { NameSheet, newGroup, rename, type NameQuestion } from './name-sheet.tsx'
import { countOf, GroupSheet, missingIn, SelectionBar } from './selection-bar.tsx'
import { actionsOf, blockOf, isWhole, kept, startedFrom, tickedAll, ticksIn, toggled, untickedAll, type BatchAction, type Selection, type Ticks } from './selection.ts'
import { newPlaylist } from '../playlists/ask.ts'
import { PlaylistSheet } from '../playlists/playlist-sheet.tsx'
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

export function WhichProfile({ profiles, current, takesFocus, choose }: { profiles: KnownProfile[]; current: string | null; takesFocus: boolean; choose(id: string): void }) {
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
  const { told, make, takeBack, forget, isMaking } = useGestures(act, isChild)
  const [asked, ask] = useState<{ group: string; channel?: string } | null>(null)
  const [naming, name] = useState<{ question: NameQuestion; save(name: string | null): void } | null>(null)
  const [moving, move] = useState<{ from: Moving; to: Moving; of: MenuOf; isOfTicked: boolean; isSaving: boolean } | null>(null)
  const [ticked, setTicked] = useState<Selection | null>(null)
  const [isGrouping, group] = useState(false)
  const [playing, chooseOf] = useState<Required<MenuOf> | null>(null)
  /** What is being done to all that is ticked: it is still told as it was when the list has it. */
  const [saving, save] = useState<Ticks | null>(null)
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
  const wasMaking = useRef(false)
  useLayoutEffect(() => {
    // It went away while its menu was open: were it to come back, the menu would not.
    if (asked && !menu) ask(null)
    // What the focus was on went away with the gesture. The list may be read again before it has it: that is not the end of it.
    if (wasMaking.current && !moving && document.activeElement === document.body) goOn()
    wasMaking.current = isMaking
    if (!saving) setTicked((before) => before && kept(before, groups))
  }, [groups, saving, isMaking])
  const tick = useCallback((its: MenuOf) => setTicked((before) => before && toggled(before, its)), [])
  const boxes = useMemo(() => ticked && { ticked, tick }, [ticked])
  const ticks = saving ?? (ticked && ticksIn(ticked, groups))
  const here = ticked && (groups.find(({ id }) => id === ticked.last.group) ?? null)
  const isSelecting = ticked !== null
  useLayoutEffect(() => {
    // The boxes took the place of the menus, or gave it back.
    if (document.activeElement === document.body) goOn(isSelecting)
  }, [isSelecting])
  /** Something is done to all of them at once: they are not ticked any more, unless there was no doing it. */
  const carryOutAll = async (gesture: Extract<Asked, { many: unknown }>): Promise<void> => {
    save(ticks)
    const isMade = await make(gesture)
    save(null)
    if (isMade) setTicked(null)
  }
  const actOnAll = (does: BatchAction) => {
    if (!ticked || !ticks) return
    const { channels } = ticks
    const first = here?.channels.find(({ id }) => channels.includes(id))
    if (here) place.current = placeOfMenu({ group: here, ...(first && { channel: first }) }, groups)
    const all = { many: ticks, profile: profile.id }
    const addAll = { many: { channels: missingIn(groups.find(({ id }) => id === 'favorites'), channels), groups: [] }, profile: profile.id }
    if (does === 'hide' || does === 'removeFavourites') return void carryOutAll({ ...all, does })
    if (does === 'addFavourites') return void carryOutAll({ ...addAll, does })
    if (does === 'addToGroup') return group(true)
    if (does === 'removeFromGroup') return void carryOutAll({ ...all, does, group: here! })
    const isOfChannels = channels.length > 0
    const from: Moving = { groups, group: isOfChannels ? here!.id : null, items: new Set(isOfChannels ? channels : ticks.groups) }
    if (does === 'toTop') return void carryOutAll({ ...all, does, group: here!, ...neighboursOf(movedTo(from, 0)) })
    forget()
    const of = isOfChannels ? { group: here!, channel: first! } : { group: groups.find(({ id }) => from.items.has(id))! }
    move({ from, to: together(from), of, isOfTicked: true, isSaving: false })
  }
  const newGroupOfAll = () => {
    group(false)
    const { channels } = ticks!
    name({ question: newGroup(null, groups, countOf(ticks!)), save: (given) => void carryOutAll({ does: 'newGroup', name: given!, many: { channels, groups: [] }, profile: profile.id }) })
  }
  const choose = (entry: Entry, its: MenuOf) => {
    ask(null)
    place.current = placeOfMenu(its, groups)
    if (entry.does === 'newGroup' || entry.does === 'rename') {
      const { does } = entry
      name({
        question: does === 'newGroup' ? newGroup(its.channel ?? null, groups) : rename(its, overlay, read.delivered),
        save: (given) => void make({ does, name: given, of: its, profile: profile.id }),
      })
    } else if (entry.does === 'move') {
      forget()
      const from: Moving = { groups, group: its.channel ? its.group.id : null, items: new Set([(its.channel ?? its.group).id]) }
      move({ from, to: from, of: its, isOfTicked: false, isSaving: false })
    } else if (entry.does === 'select') setTicked(startedFrom(its))
    else if (entry.does === 'toPlaylist') chooseOf(its as { group: ShownGroup; channel: ShownChannel })
    else void make({ ...entry, of: its, profile: profile.id })
  }
  const drags: Drags = {
    blockOf: (its) => (ticked ? blockOf(ticked, groups, its) : new Set([its.channel.id])),
    drop: (its, to, between) => {
      place.current = placeOfMenu(its, to.groups)
      return to.items.size > 1
        ? carryOutAll({ does: 'move', ...between, many: { channels: idsOf(to), groups: [] }, group: its.group, profile: profile.id })
        : make({ does: 'move', ...between, of: its, profile: profile.id })
    },
    hide: (its) => choose(its.channel ? { does: 'hideChannel' } : { does: 'hide', item: its.group.id }, its),
    // What a finger does without meaning to could not be taken back by a child. While several are ticked, it is the bar that hides.
    canHide: ({ group, channel }) => !isChild && !ticked && (channel !== undefined || isMade(group)),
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
    const { from, to, of: its, isOfTicked } = moving
    if (!isAsItWas(from, to)) {
      // The new order stays in sight until the list has it.
      move({ ...moving, isSaving: true })
      const asked = { does: 'move', ...neighboursOf(to), profile: profile.id } as const
      if (isOfTicked) {
        const ids = idsOf(to)
        await carryOutAll({ ...asked, many: to.group === null ? { channels: [], groups: ids } : { channels: ids, groups: [] }, group: to.group === null ? null : its.group })
      } else await make({ ...asked, of: its })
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
          <ChannelList groups={groups} showsNumbers={list.showsNumbers} open={act && !ticked ? open : null} boxes={boxes} drags={act ? drags : null} />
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
            naming.save(given)
          }}
          close={() => name(null)}
        />
      )}
      {playing && (
        <PlaylistSheet
          channel={playing.channel}
          playlists={list.playlists}
          choose={(playlist) => {
            chooseOf(null)
            void make({ does: 'addToPlaylist', playlist, of: playing, profile: profile.id })
          }}
          make={() => {
            chooseOf(null)
            name({ question: newPlaylist(playing.channel.name, list.playlists), save: (given) => void make({ does: 'newPlaylist', name: playlistName(given!), of: playing, profile: profile.id }) })
          }}
          close={() => chooseOf(null)}
        />
      )}
      {isGrouping && ticks && (
        <GroupSheet
          ticks={ticks}
          groups={groups}
          choose={(to) => {
            group(false)
            void carryOutAll({ does: 'addToGroup', group: to, many: { channels: missingIn(to, ticks.channels), groups: [] }, profile: profile.id })
          }}
          make={newGroupOfAll}
          close={() => group(false)}
        />
      )}
      {act && (
        <Foot>
          <ToldLast
            told={told}
            forget={forget}
            takeBack={() => {
              // Its button goes away under the focus.
              goOn()
              takeBack()
            }}
          />
          {ticked && ticks && !moving && groups.length > 0 && (
            <SelectionBar
              ticks={ticks}
              actions={actionsOf(ticked, groups)}
              here={here && here.channels.length > 0 && !isWhole(ticked, here) ? here : null}
              isSaving={saving !== null}
              act={actOnAll}
              tickAll={() => setTicked(tickedAll(ticked, here!))}
              untickAll={() => setTicked(untickedAll(ticked))}
              end={() => {
                const { group: at, channel } = ticked.last
                const its = of({ group: at, ...(channel !== null && { channel }) }, groups)
                place.current = its && placeOfMenu(its, groups)
                setTicked(null)
              }}
            />
          )}
        </Foot>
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
export const Top = ({ children }: { children: ComponentChildren }) => (
  <Edge name="top">
    {children}
  </Edge>
)
/** The same under the list. */
const Foot = ({ children }: { children: ComponentChildren }) => (
  <Edge name="bottom">
    {children}
  </Edge>
)

function Edge({ name, children }: { name: 'top' | 'bottom'; children: ComponentChildren }) {
  const keeps = `scroll-padding-${name}`
  const area = useRef<HTMLDivElement>(null)
  const fit = () => void area.current?.closest('main')?.style.setProperty(keeps, `${area.current.offsetHeight}px`)
  // Each time what is in it changes, before anything that is drawn with it is brought into sight.
  useLayoutEffect(fit)
  useLayoutEffect(() => {
    const main = area.current?.closest('main')
    if (!main) return
    const resized = new ResizeObserver(fit)
    resized.observe(area.current!)
    return () => {
      resized.disconnect()
      main.style.removeProperty(keeps)
    }
  }, [])
  return (
    <div ref={area} class={name === 'top' ? 'list-head' : 'list-foot'}>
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
