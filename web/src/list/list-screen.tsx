import { useCallback, useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { DeviceSettings } from '../devices/device-settings.ts'
import { playersOf } from '../devices/engine-choice.tsx'
import { titleOf as titleOfItem } from '../hidden/hidden-lines.ts'
import { Both, Down, Eye, IconDrawing, More, Move, Plus, Sort, Star } from '../icons.tsx'
import { language, number, plural, text } from '../language.ts'
import { backToPlaylists, endFilling, filters, filterShown, groupShown, leaveGroup, playlistToFill, showOnly, soughtHere, tellGroup, tellShown, type Filter } from '../navigation.ts'
import { newPlaylist } from '../playlists/ask.ts'
import { lackedBy } from '../playlists/as-groups.ts'
import { PlaylistSheet } from '../playlists/playlist-sheet.tsx'
import { HeldBack } from '../profiles/held-back.tsx'
import { isHeld, isOpened as isPinGiven, isShut } from '../profiles/lock.ts'
import { nameOfProfile } from '../profiles/profile-detail.ts'
import { goToProfile, Shut } from '../profiles/shut.tsx'
import { playlistName, type KnownProfile, type Overlay, type ShownChannel, type ShownGroup, type Source } from '../shared/shared.mjs'
import { isWide } from '../wide.ts'
import { ChannelList } from './channel-list.tsx'
import { Foot, Top } from './edges.tsx'
import { effectiveList, readRanking, type ListedSource, type Ranking, type SourceState } from './effective-list.ts'
import { Find } from './find.tsx'
import { goToGroup, GroupRows, TriBox, triOf } from './group-rows.tsx'
import { entriesOf, isMade, isOfChild, type Asked, type Chosen, type MenuOf } from './item-menu.ts'
import { ItemSheet } from './item-sheet.tsx'
import { goToLine, idOf, Lines, type AnyLine, type Line } from './lines.tsx'
import { idsOf, isAsItWas, neighboursOf, type Moving } from './move.ts'
import { MoveBar } from './move-bar.tsx'
import { MoveSheet } from './move-sheet.tsx'
import { NameSheet, newGroup, rename, type NameQuestion } from './name-sheet.tsx'
import { titleOf } from './names.ts'
import { Asking, PickPlace } from './pick-place.tsx'
import { regroupingOf } from './qualities.ts'
import { filterNames, FilterSheet, HiddenOrderSheet, OrderSheet, RankingSheet, rankingNames } from './order-sheets.tsx'
import { keepProfile, keepRanking, profileToOpen, rankingHere } from './profile-choice.ts'
import { besideOf, endOf, hiddenAs, inOrder, isWhole, kept, missingIn, none, placesOf, range, stillWhole, toggled, type Selection, type Wholes } from './selection.ts'
import { onlyWay, showThese, ShowSheet, type NotShown, type ShowAgain } from './show-sheet.tsx'
import { SelectionBar, type BarAction } from './selection-bar.tsx'
import { useSought } from './sought.ts'
import { ToldLast, useGestures, type Act } from './told.tsx'
import { isHiddenByGroup, isOrderedByName, orderByName } from './view.ts'
import type { OtherDevice } from './vault-list.tsx'
import { hasAdults, useLater, wholeList, type WholeList } from './whole.ts'

type Listed = {
  overlay: Overlay
  /** The other devices that open the vault. */
  devices?: OtherDevice[]
  read: { sources: ListedSource[]; delivered: Source[] }
  /** Whether something that the other devices wrote is known not to be here. */
  isMissing: boolean
  /** Whether the channels of some source are yet to come. */
  isReading?: boolean | undefined
  /** Makes what is asked of a channel, of several or of a group. */
  act: Act
}

/** The list of the profile that is open in this browser, once its PIN was given if it is to be, and which one to open when nobody said. */
export function ListScreen(listed: Listed) {
  const { profiles } = listed.overlay
  const profile = profileToOpen(profiles)
  if (profiles.length === 0) return <p class="hint">{text('list_empty')}</p>
  if (!profile) return <WhichProfile overlay={listed.overlay} />
  if (isShut(listed.overlay, profile.id)) return <Shut profile={profile} />
  return <ProfileList key={profile.id} {...listed} profile={profile} />
}

export const WhichProfile = ({ overlay }: { overlay: Overlay }) => (
  <>
    <h2 class="question">{text('site_profile_ask')}</h2>
    <div class="menu">
      {overlay.profiles.map(({ id, name }) => (
        <button key={id} type="button" onClick={() => (isShut(overlay, id) ? goToProfile : keepProfile)(id)}>
          {nameOfProfile({ name })}
        </button>
      ))}
    </div>
  </>
)

/** The ranking that has the group of this identifier, null for those that every ranking has. */
const rankingOf = (group: string | null): Ranking | null => readRanking(group?.split('/')[0])

/** What is ticked, and the groups that were as wholes. */
const nothing: { ticked: Selection; wholes: Wholes } = { ticked: none, wholes: none }
const groupsOf = (from: Pick<WholeList, 'groupsBy'>, ids: Wholes) => [...ids].flatMap((id) => from.groupsBy(rankingOf(id)!).find((group) => group.id === id) ?? [])

/** Where the focus goes on from: a line of the channels or of the groups, by its place, as what was there may be gone, and what of it. */
type Place = { in: 'lines' | 'groups'; at: number; part: string }

function ProfileList({ overlay, devices, read, isMissing, isReading = false, act, profile }: Listed & { profile: KnownProfile }) {
  const wide = isWide.value
  const opened = groupShown.value
  const list = useMemo(() => effectiveList(overlay, profile.id, read), [overlay, profile.id, read])
  const [chosen, chooseRanking] = useState(() => rankingHere(profile.id))
  const ranking = rankingOf(opened) ?? chosen ?? list.ranking
  const groups = useMemo(() => list.groupsBy(ranking), [list, ranking])
  const isChild = useMemo(() => isOfChild(overlay, profile.id), [overlay, profile.id])
  /** What it hid it sees, whatever the PIN opened. */
  const isHeldBack = isHeld(overlay, profile.id)
  const filter = filterShown.value
  /** Null when nothing is hidden, undefined until that is known. */
  const whole = useLater(() => wholeList(overlay, profile.id, read, list, isChild), [list, isChild], filter !== 'shown' || (opened !== null && !groups.some(({ id }) => id === opened)))
  /** The groups as they are looked at, with what does not show or not; `groups` are those of the TV. */
  const viewed = useMemo(() => (filter === 'shown' ? groups : filter === 'hidden' ? (whole?.hiddenBy(ranking) ?? []) : (whole?.groupsBy(ranking) ?? groups)), [groups, whole, filter, ranking])
  const isOpened = ({ id }: ShownGroup) => id === opened
  // With the room for both, some group is always open, but for what is hidden, which begins with the last ones.
  const lookedAt = viewed.find(isOpened) ?? (wide && opened === null && filter !== 'hidden' ? (viewed.find(isMade) ?? viewed[0] ?? null) : null)
  // One that has nothing to be looked at is one all the same.
  const here = lookedAt ?? (opened === null ? null : (groups.find(isOpened) ?? whole?.groupsBy(ranking).find(isOpened) ?? null))
  /** The same as the TV has it, for what is done to it. */
  const own = groups.find(({ id }) => id === here?.id) ?? null
  const isByDate = filter === 'hidden' && opened === null && (wide || !isHiddenByGroup.value)
  const favourites = useMemo(() => new Set(groups.find(({ id }) => id === 'favorites')?.channels.map(({ id }) => id)), [groups])

  const [typed, type] = useState('')
  const [isFinding, find] = useState(false)
  const lookedIn = useMemo(() => (here && !wide ? (lookedAt ? [lookedAt] : []) : viewed), [viewed, here, lookedAt, wide])
  const sought = useSought(typed, lookedIn)
  const lines = useMemo((): AnyLine[] => {
    const lineOf = (channel: ShownChannel, isElsewhere: boolean): Line => {
      const isOff = filter === 'hidden' || (filter === 'all' && whole?.isOffIn(isElsewhere ? null : lookedAt!.id, channel.id))
      const off = isOff ? whole?.off.get(channel.id) : undefined
      return off ? { channel, isElsewhere, off: { ...off, names: namesOf(off.by, whole!) } } : { channel, isElsewhere }
    }
    if (sought) return sought.map((channel) => lineOf(channel, true))
    if (isByDate) return whole ? byDate(whole, lineOf) : []
    if (!lookedAt) return []
    const its = (isOrderedByName.value ? byName(lookedAt.channels) : lookedAt.channels).map((channel) => lineOf(channel, false))
    // All of them are hidden: it is enough to say so once.
    return filter === 'hidden' ? its.map((line) => ({ ...line, at: null })) : its
  }, [lookedAt, whole, filter, isByDate, sought, isOrderedByName.value, language.value])
  /** Those that can be ticked: a child has no way to show anything again. */
  const tickable = useMemo(() => lines.flatMap((line) => ('item' in line || (line.off && isHeldBack) ? [] : [line.channel])), [lines, isHeldBack])
  const isGone = opened !== null && !here
  const showsGroups = !wide && opened === null && !sought && !isByDate

  /** What is told of a gesture is told of the list that has it. */
  const drawn = useRef({ overlay, delivered: read.delivered, ranking })
  drawn.current = { overlay, delivered: read.delivered, ranking }
  const { told, make, takeBack, forget, isMaking } = useGestures(act, () => isHeld(overlay, profile.id), () => drawn.current)
  const [asked, ask] = useState<{ group: string; channel?: string } | null>(null)
  const [naming, name] = useState<{ question: NameQuestion; save(name: string | null): void } | null>(null)
  const [moving, move] = useState<{ from: Moving; to: Moving; of: ShownGroup; isSaving: boolean } | null>(null)
  /** What is to go into a playlist: the channel of a menu, or all that is ticked. */
  const [playing, chooseOf] = useState<Required<MenuOf> | 'ticked' | null>(null)
  const [sheet, open] = useState<'ranking' | 'order' | 'hidden' | 'filter' | null>(null)
  /** What does not show, and may in more than one way. */
  const [showing, tellWhy] = useState<NotShown | null>(null)
  const [{ ticked, wholes }, setTicked] = useState(nothing)
  /** What is to be put elsewhere: all that is ticked, or the channel of a menu. */
  const [placing, place] = useState<Placing | null>(null)
  /** The same once it is beside a channel that is yet to be touched. */
  const [picking, pick] = useState<(Placing & { end: 'before' | 'after'; group: string }) | null>(null)
  /** The last line that was ticked, and the one that was before it. */
  const [ends, setEnds] = useState<{ from: string | null; to: string } | null>(null)
  const [isSaving, save] = useState(false)
  /** What the last gesture was of, for taking it back to tick it again. */
  const wasTicked = useRef(nothing)

  const field = useRef<HTMLInputElement>(null)
  const last = useRef<Place | null>(null)
  const goOn = (isToShow = false) => {
    if (!last.current) return
    const { in: area, at, part } = last.current
    if (!(area === 'groups' ? goToGroup : goToLine)(at, part, isToShow)) document.querySelector<HTMLElement>('h1')?.focus()
  }
  const lineOf = (id: string) => lines.findIndex((line) => idOf(line) === id)
  const placeOf = ({ group, channel }: MenuOf): Place => {
    if (channel) return { in: 'lines', at: Math.max(0, lineOf(channel.id)), part: '.open' }
    return showsGroups ? { in: 'groups', at: viewed.findIndex(({ id }) => id === group.id), part: '.open' } : { in: 'lines', at: 0, part: '.open' }
  }

  useLayoutEffect(() => {
    tellGroup(!wide && here ? titleOf(here) : null)
    return () => tellGroup(null)
  }, [wide, here, language.value])
  useTop(picking ? null : topOf(filter, wide ? (here?.id ?? '') : (opened ?? '')))
  const former = useRef(opened)
  useLayoutEffect(() => {
    if (former.current === opened) return
    const from = former.current
    former.current = opened
    type('')
    find(false)
    if (wide) return
    if (opened !== null) document.querySelector<HTMLElement>('h1')?.focus()
    else goToGroup(Math.max(0, viewed.findIndex(({ id }) => id === from)), '.open', true)
  }, [opened])
  useLayoutEffect(() => {
    // What the search opens the list at, once it is there.
    const its = soughtHere()
    if (!its || !('group' in its) || its.group !== here?.id) return
    const at = its.channel === null ? -1 : lineOf(its.channel)
    if (its.channel !== null && at < 0) return
    tellShown()
    if (at >= 0) goToLine(at, '.open', true, true)
  }, [lines])

  const menu = asked && of(asked, groups)
  /** Of the channel of the menu, unless each quality has its own line anyway. */
  const line = menu?.channel && overlay.layoutOf(profile.id).groupsVariants ? menu.channel : null
  const regrouping = useMemo(() => (line ? regroupingOf(overlay, profile.id, read.delivered, line) : { isAlone: false, separated: [] }), [overlay, profile.id, read, line])
  const players = useMemo(() => (menu?.channel ? playersOf(new DeviceSettings(overlay, profile.id, isPinGiven.value), devices ?? [], menu.channel) : []), [overlay, devices, profile.id, menu?.channel])
  const wasMaking = useRef(false)
  /** What the ticks were last made to agree with. */
  const agreed = useRef({ list, whole })
  useLayoutEffect(() => {
    // It went away while its menu was open: were it to come back, the menu would not.
    if (asked && !menu) ask(null)
    // What the focus was on went away with the gesture. The list may be read again before it has it: that is not the end of it.
    if (isSaving) return
    if (wasMaking.current && !moving && document.activeElement === document.body) goOn()
    wasMaking.current = isMaking
    const former = agreed.current
    agreed.current = { list, whole }
    setTicked((before) => {
      const ticked = kept(before.ticked, groups, whole?.off)
      if (ticked === before.ticked) return before
      if (ticked.size === 0) return nothing
      // The group may have left with them: it is looked for where it was.
      const were = [former.list, ...(former.whole ? [former.whole] : [])].flatMap((from) => groupsOf(from, before.wholes))
      return { ticked, wholes: stillWhole(before.wholes, [...before.ticked].filter((id) => !ticked.has(id)), were) }
    })
  }, [groups, whole, isSaving, isMaking])
  const isBarShown = ticked.size > 0
  useLayoutEffect(() => {
    // The bar goes with the button that was pressed in it.
    if (!isBarShown && document.activeElement === document.body) goOn()
  }, [isBarShown])

  const showAgain = (asked: ShowAgain) => {
    tellWhy(null)
    wasTicked.current = nothing
    void make({ ...asked, profile: profile.id })
  }
  const between = useMemo(() => (ends?.from ? range(tickable.map(({ id }) => id), ends.from, ends.to).filter((id) => !ticked.has(id)).length : 0), [tickable, ends, ticked])
  const tickBetween = (one: string, other: string) => {
    const its = range(tickable.map(({ id }) => id), one, other)
    setTicked((before) => ({ ...before, ticked: new Set([...before.ticked, ...(its.length > 0 ? its : [other])]) }))
    setEnds({ from: null, to: other })
  }
  /** Ticks or unticks them, being all of `group` when there is one. */
  const toggle = (channels: string[], group: string | null = null) => {
    setTicked((before) => {
      const next = toggled(before.ticked, channels)
      const still = stillWhole(before.wholes, channels.filter((id) => !next.has(id)), groupsOf(whole ?? list, before.wholes))
      return { ticked: next, wholes: group !== null && channels.every((id) => next.has(id)) ? new Set([...still, group]) : still }
    })
  }
  const untick = () => {
    setTicked(nothing)
    setEnds(null)
  }
  const doOfLine = useRef({ open: (_: Line) => {}, tick: (_: Line, _isWithShift: boolean) => {}, eye: (_: AnyLine) => {} })
  doOfLine.current = {
    open: ({ channel, off }) => {
      last.current = { in: 'lines', at: Math.max(0, lineOf(channel.id)), part: '.open' }
      if (!off) ask({ group: groupWith(channel.id)?.id ?? '', channel: channel.id })
      else if (!isHeldBack) tellWhy({ title: channel.name, channel: channel.id, off })
    },
    tick: ({ channel: { id } }, isWithShift) => {
      if (isWithShift && ends) return tickBetween(ends.to, id)
      toggle([id])
      setEnds(ticked.has(id) ? null : { from: ends && ticked.has(ends.to) ? ends.to : null, to: id })
    },
    eye: (line) => {
      last.current = { in: 'lines', at: Math.max(0, lineOf(idOf(line))), part: '.eye' }
      if ('item' in line) return showAgain(showThese([line.item.id], titleOfItem(line.item)))
      const { channel, off } = line
      if (off) return askToShow({ title: channel.name, channel: channel.id, off }, null)
      wasTicked.current = nothing
      void make({ does: 'hideChannel', of: { group: groupWith(channel.id) ?? viewed[0]!, channel }, profile: profile.id })
    },
  }
  /** The one that is open if it can be, for what is done of a channel that shows: it may have just gone. */
  const groupWith = (channel: string) => (own && own.channels.some(({ id }) => id === channel) ? own : placesOf([channel], groups, null)[0]?.group)
  const askToShow = (its: NotShown, group: string | null) => {
    const only = onlyWay(its, group)
    if (only) showAgain(only)
    else tellWhy(its)
  }
  const eyeOfGroup = (group: ShownGroup, isOff: boolean) => {
    last.current = { in: 'groups', at: viewed.findIndex(({ id }) => id === group.id), part: '.eye' }
    wasTicked.current = nothing
    if (!isOff) return void make({ does: 'hide', item: group.id, of: { group }, profile: profile.id })
    const offs = group.channels.flatMap(({ id }) => whole?.off.get(id) ?? [])
    const by = [...new Set(offs.flatMap((off) => off.by))]
    askToShow({ title: titleOf(group), channel: null, off: { by, channels: by.length > 0 ? [] : offs.flatMap(({ channels }) => channels) } }, group.id)
  }
  const openLine = useCallback((line: Line) => doOfLine.current.open(line), [])
  const tickLine = useCallback((line: Line, isWithShift: boolean) => doOfLine.current.tick(line, isWithShift), [])
  const eyeOfLine = useCallback((line: AnyLine) => doOfLine.current.eye(line), [])

  /** Something is done to all of them at once: they are not ticked any more, unless there was no doing it. */
  const carryOut = async (gesture: Extract<Asked, { many: unknown }>, isOfTicked = true): Promise<boolean> => {
    last.current = { in: showsGroups ? 'groups' : 'lines', at: Math.max(0, showsGroups ? (last.current?.at ?? 0) : lines.findIndex((line) => gesture.many.includes(idOf(line)))), part: '.open' }
    save(true)
    const its = isOfTicked ? { ticked, wholes } : nothing
    const isMade = await make(gesture)
    save(false)
    if (!isMade) return false
    wasTicked.current = its
    if (gesture.does === 'toEnd' || gesture.does === 'beside') orderByName(false)
    if (isOfTicked) untick()
    return true
  }
  /** The groups with what is ticked in them, whether or not it shows. */
  const full = useMemo(() => (whole && [...ticked].some((id) => whole.off.has(id)) ? whole.groupsBy(ranking) : groups), [ticked, whole, groups, ranking])
  const fullHere = full.find(({ id }) => id === here?.id) ?? null
  const channels = useMemo(() => inOrder(ticked, full, fullHere), [ticked, full, fullHere])
  /** What is hidden with others and shows where the user put it can be hidden from there, and shown again elsewhere. */
  const unseen = useMemo(() => channels.filter((id) => whole?.off.has(id)), [channels, whole])
  const seen = useMemo(() => {
    const there = new Set(unseen.length > 0 ? groups.flatMap(({ channels }) => channels.map(({ id }) => id)) : [])
    return unseen.length > 0 ? channels.filter((id) => there.has(id) || !whole?.off.has(id)) : channels
  }, [channels, unseen, groups])
  const manyTitle = plural('selection_channels', channels.length)
  const all = { many: channels, profile: profile.id }
  const areFavourites = channels.every((id) => favourites.has(id))
  const actions: BarAction[] = [
    ...(seen.length > 0 ? [{ name: text('selection_hide'), icon: <IconDrawing name="hidden" />, act: () => void carryOut({ ...all, ...hiddenAs(seen, wholes, groupsOf(list, wholes)), does: 'hide' }) }] : []),
    ...(unseen.length > 0 ? [{ name: text('hidden_items_show_action'), icon: <Eye />, act: () => void carryOut({ ...all, many: unseen, does: 'showAlone', groups: [...wholes], title: null }) }] : []),
    { name: text('site_select_move'), icon: <Move />, act: () => place({ title: manyTitle, channels, isOfTicked: true }) },
    ...(isHeldBack ? [] : [{ name: text('site_select_playlist'), icon: <Plus />, act: () => chooseOf('ticked') }]),
    {
      name: text(areFavourites ? 'site_select_not_favourite' : 'site_select_favourite'),
      icon: <Star />,
      act: () => void carryOut(areFavourites ? { ...all, does: 'removeFavourites' } : { ...all, many: channels.filter((id) => !favourites.has(id)), does: 'addFavourites' }),
    },
  ]

  /** The one that all this is for, if the list was opened to fill it. */
  const filled = isHeldBack ? undefined : list.playlists.find(({ id }) => id === playlistToFill.value)
  const lacking = useMemo(() => (filled ? lackedBy(filled, channels) : []), [filled, channels])
  const filling: BarAction[] = filled
    ? [
        {
          name: text('menu_add_to_group', filled.name),
          icon: <Plus />,
          isIdle: lacking.length === 0,
          act: () => void carryOut({ many: lacking, profile: profile.id, does: 'addToPlaylist', playlist: filled }).then((isDone) => isDone && endFilling()),
        },
      ]
    : []
  /** With the channel, if `its` is one. */
  const nameNewPlaylist = (its: MenuOf) =>
    name({ question: newPlaylist(its.channel?.name ?? null, list.playlists), save: (given) => void make({ does: 'newPlaylist', name: playlistName(given!), of: its, profile: profile.id }) })
  const nameNewForTicked = () => name({ question: newPlaylist(manyTitle, list.playlists), save: (given) => void carryOut({ ...all, does: 'newPlaylist', name: playlistName(given!) }) })
  const choose = (entry: Chosen, its: MenuOf) => {
    ask(null)
    last.current = placeOf(its)
    wasTicked.current = nothing
    if (entry.does === 'newGroup' || entry.does === 'rename') {
      const { does } = entry
      name({
        question: does === 'newGroup' ? newGroup(its.channel ?? null, groups) : rename(its, overlay, read.delivered),
        save: (given) => void make({ does, name: given, of: its, profile: profile.id }),
      })
    } else if (entry.does === 'newPlaylist') nameNewPlaylist(its)
    else if (entry.does === 'move' && its.channel) place({ title: its.channel.name, channels: [its.channel.id], isOfTicked: false })
    else if (entry.does === 'move') {
      forget()
      const from: Moving = { groups, group: null, items: new Set([its.group.id]) }
      move({ from, to: from, of: its.group, isSaving: false })
    } else if (entry.does === 'toPlaylist') chooseOf(its as Required<MenuOf>)
    else void make({ ...entry, of: its, profile: profile.id })
  }

  const wasMoving = useRef(false)
  useLayoutEffect(() => {
    if (wasMoving.current && !moving && !picking) goOn(true)
    wasMoving.current = moving !== null || picking !== null
  }, [moving, picking])
  /** As the TV has it: what does not show is no place to go beside. */
  const pickedIn = picking && (groups.find(({ id, channels }) => id === picking.group && channels.some(({ id }) => !picking.channels.includes(id))) ?? null)
  useLayoutEffect(() => {
    if (picking && !pickedIn) pick(null)
  }, [picking, pickedIn])
  const saveMove = async () => {
    const { from, to, of: group } = moving!
    if (!isAsItWas(from, to)) {
      // The new order stays in sight until the list has it.
      move({ ...moving!, isSaving: true })
      if (showsGroups) last.current = { in: 'groups', at: to.groups.findIndex(({ id }) => id === idsOf(to)[0]), part: '.open' }
      await make({ does: 'move', ...neighboursOf(to), of: { group }, profile: profile.id })
    }
    move(null)
  }

  const others = list.sources.filter(({ state }) => state !== 'ready')
  if (moving) {
    return (
      <>
        <Top>
          <MoveBar moving={moving.to} isSaving={moving.isSaving} move={(to) => move({ ...moving, to })} save={() => void saveMove()} cancel={() => move(null)} />
        </Top>
        <ChannelList groups={moving.to.groups} showsNumbers={false} open={null} moved={moving.to} />
      </>
    )
  }
  if (picking && pickedIn) {
    const { title, channels, end, isOfTicked } = picking
    return (
      <PickPlace
        title={title}
        channels={channels}
        group={pickedIn}
        end={end}
        favourites={favourites}
        showsNumbers={list.showsNumbers}
        delivered={read.delivered}
        isWide={wide}
        put={(at) => {
          const group = full.find(({ id }) => id === pickedIn.id) ?? pickedIn
          const between = besideOf(pickedIn, channels, end, at.id)
          pick(null)
          if (between) void carryOut({ does: 'beside', end, at, many: channels, place: { group, channels, ...between }, profile: profile.id }, isOfTicked)
        }}
        cancel={() => pick(null)}
      />
    )
  }
  /** Those of a group: what comes there later goes with it, if it can be known by itself. Of what is hidden, a group is whole when it is hidden itself. */
  const tickAll = (all: { id: string }[], group: ShownGroup | null) => {
    toggle(all.map(({ id }) => id), group && isMade(group) && (filter !== 'hidden' || whole?.lines.has(group.id)) ? group.id : null)
    setEnds(null)
  }
  const tri = triOf(tickable, ticked)
  const notices = (
    <div role="status">
      {isMissing && <p class="card">{text('vault_missing')}</p>}
      {others.map(({ id, name, state }) => state !== 'ready' && <Notice key={id} name={name} state={state} />)}
    </div>
  )
  const rows = (
    <GroupRows
      groups={viewed}
      here={wide ? (here?.id ?? null) : null}
      ticked={ticked}
      tickAll={tickAll}
      leave={(group) => tops.delete(topOf(filter, group))}
      isOff={(group) => filter !== 'shown' && whole != null && group.channels.every(({ id }) => whole.isOffIn(group.id, id))}
      canTick={isHeldBack ? ({ id }, group) => filter === 'shown' || !whole?.isOffIn(group.id, id) : null}
      eye={eyeOfGroup}
      isFree={!isHeldBack}
    />
  )
  const looked = (
    <>
      {sought ? (
        <p class="hint" role="status">
          {sought.length > 0 ? plural('site_search_found', sought.length) : text('search_none')}
        </p>
      ) : (
        (here || isByDate) && <h2 class="heard">{here ? titleOf(here) : text('site_filter_hidden')}</h2>
      )}
      {(tickable.length > 0 || (own && !sought)) && (
        <div class="cap">
          {tickable.length > 0 && (
            <label>
              <TriBox tri={tri} tick={() => tickAll(tickable, sought ? null : here)} />
              {tri === 'all' ? text('selection_untick_all') : text('site_list_tick_all', number(tickable.length))}
            </label>
          )}
          {own && !sought && (
            <button type="button" class="more" aria-label={text('menu_open_of', titleOf(own))} aria-haspopup="dialog" onClick={() => ask({ group: own.id })}>
              <More />
            </button>
          )}
        </div>
      )}
      {isHeldBack && filter !== 'shown' && lines.length > tickable.length && <HeldBack why="site_hidden_child" />}
      {(here || isByDate) && !sought && lines.length === 0 && (
        <p class="hint">{text(isByDate ? 'hidden_items_none' : filter === 'hidden' ? 'site_hidden_none_here' : lookedAt ? 'list_group_empty' : 'site_hidden_all_here')}</p>
      )}
      <Lines
        key={sought ? 'sought' : `${filter} ${here?.id}`}
        label={here && !sought ? titleOf(here) : text('nav_list')}
        lines={lines}
        ticked={ticked}
        favourites={favourites}
        showsNumbers={list.showsNumbers}
        delivered={read.delivered}
        isWide={wide}
        isFree={!isHeldBack}
        open={openLine}
        tick={tickLine}
        eye={eyeOfLine}
      />
    </>
  )
  const page = isGone && isReading ? (
    <p class="hint" role="status">
      {text('site_list_receiving')}
    </p>
  ) : isGone ? (
    <>
      {!others.some(({ state }) => state === 'unanswered') && <p class="hint">{text('site_list_group_gone')}</p>}
      <button type="button" class="secondary" onClick={leaveGroup}>
        {text('site_list_to_groups')}
      </button>
    </>
  ) : viewed.length === 0 && !here && !isByDate ? (
    others.length === 0 && <p class="hint">{text(filter === 'hidden' ? 'hidden_items_none' : whole ? 'site_hidden_all_here' : 'list_empty')}</p>
  ) : showsGroups ? (
    rows
  ) : (
    looked
  )
  const byRanking: BarAction = { name: text(rankingNames[ranking]), icon: <Sort />, act: () => open('ranking') }
  const byHidden: BarAction = { name: text(isHiddenByGroup.value ? 'site_hidden_by_group' : 'site_hidden_recent'), icon: <Sort />, act: () => open('hidden') }
  const show = (next: Filter) => {
    showOnly(next)
    if (wide && next === 'hidden') leaveGroup()
  }
  /** Null until it is known. */
  const hiddenHere = whole === undefined ? null : here && !wide ? (whole?.hiddenBy(ranking).find(({ id }) => id === here.id)?.channels.length ?? 0) : (whole?.count ?? 0)
  const nameOf = (its: Filter) => (its === 'hidden' && hiddenHere !== null ? `${text(filterNames.hidden)} ${number(hiddenHere)}` : text(filterNames[its]))
  const drawingOf = (its: Filter) => (its === 'shown' ? <Eye /> : its === 'hidden' ? <IconDrawing name="hidden" /> : <Both />)
  const byFilter: BarAction = { name: nameOf(filter), icon: drawingOf(filter), act: () => open('filter') }
  /** The other of the two that matter most. */
  const other = filter === 'hidden' ? 'shown' : 'hidden'
  const flip: BarAction = { name: nameOf(other), icon: drawingOf(other), act: () => show(other) }
  const byOrder: BarAction = { name: text(isOrderedByName.value ? 'site_order_name' : 'site_order_tv'), icon: <Sort />, act: () => open('order') }
  const finding: BarAction = {
    name: text('site_list_find'),
    icon: <IconDrawing name="search" />,
    act: () => {
      // Drawing waits for the tap to be over, and by then a phone no longer opens its keyboard for the field.
      if (field.current) field.current.closest<HTMLElement>('.list-head')!.hidden = false
      field.current?.focus()
      find(true)
    },
  }
  const search = (
    <Find
      field={field}
      label={here && !wide ? text('site_list_find_in', titleOf(here)) : text('site_list_find_channel')}
      typed={typed}
      type={type}
      close={
        wide
          ? null
          : () => {
              type('')
              find(false)
              document.querySelector<HTMLElement>('.thumb button:last-child')?.focus()
            }
      }
    />
  )
  const foot = (
    <Foot>
      <ToldLast
        told={told}
        forget={forget}
        takeBack={() => {
          // Its button goes away under the focus.
          goOn()
          const again = wasTicked.current
          void takeBack().then((isUndone) => isUndone && setTicked((before) => (before.ticked.size > 0 ? before : again)))
        }}
      />
      {filled && ticked.size === 0 && <Asking ask={text('site_fill', filled.name)} giveUp={backToPlaylists} />}
      {ticked.size > 0 ? (
        <SelectionBar
          count={ticked.size}
          actions={filled ? filling : actions}
          between={between}
          tickBetween={() => {
            // Its button goes away under the focus.
            goToLine(Math.max(0, lineOf(ends!.to)), 'input')
            tickBetween(ends!.from!, ends!.to)
          }}
          isSaving={isSaving}
          end={() => {
            untick()
            document.querySelector<HTMLElement>('.cap input, .groups input')?.focus()
          }}
        />
      ) : (
        !wide && (groups.length > 0 || whole) && !isGone && <Thumb actions={[byFilter, flip, ...(sought ? [] : here ? [byOrder] : [filter === 'hidden' ? byHidden : byRanking]), finding]} />
      )}
    </Foot>
  )
  return (
    <>
      {wide ? (
        <div class="two">
          <div class="side">
            {search}
            <div class="filters" role="group" aria-label={text('site_filter')}>
              {filters.map((its) => (
                <button key={its} type="button" aria-pressed={its === filter} onClick={() => show(its)}>
                  {drawingOf(its)}
                  <b>{text(filterNames[its])}</b>
                  {its === 'hidden' && hiddenHere !== null && <small>{number(hiddenHere)}</small>}
                </button>
              ))}
            </div>
            <div class="orders">
              {(isByDate ? [byRanking] : [byOrder, byRanking]).map(({ name, act }) => (
                <button key={name} type="button" onClick={act}>
                  {name}
                  <Down />
                </button>
              ))}
            </div>
            {filter === 'hidden' && (
              <button type="button" class="row every" aria-current={isByDate || undefined} onClick={leaveGroup}>
                <b>{text('site_hidden_groups')}</b>
                {hiddenHere !== null && <small>{number(hiddenHere)}</small>}
              </button>
            )}
            {rows}
          </div>
          <div class="right">
            {notices}
            {page}
            {foot}
          </div>
        </div>
      ) : (
        <>
          <Top isHidden={!isFinding || (groups.length === 0 && !whole)}>{search}</Top>
          {(opened === null || isGone) && !sought && notices}
          {page}
          {foot}
        </>
      )}
      {sheet === 'ranking' && (
        <RankingSheet
          ranking={ranking}
          rank={(next) => {
            keepRanking(profile.id, next)
            chooseRanking(next)
            leaveGroup()
          }}
          close={() => open(null)}
        />
      )}
      {sheet === 'hidden' && <HiddenOrderSheet close={() => open(null)} />}
      {sheet === 'filter' && <FilterSheet show={show} close={() => open(null)} />}
      {showing && whole && <ShowSheet of={showing} whole={whole} keepsAdults={!isHeldBack && hasAdults(read.delivered, showing.off.by)} show={showAgain} close={() => tellWhy(null)} />}
      {sheet === 'order' && <OrderSheet close={() => open(null)} />}
      {menu && (
        <ItemSheet
          of={menu}
          entries={entriesOf(menu, { groups, ranking, hidden: new Set(overlay.elementsOf(`hidden/${profile.id}`)), isChild: isHeldBack, hasEngines: players.length > 0, ...regrouping })}
          separated={regrouping.separated}
          players={players}
          delivered={read.delivered}
          choose={(entry) => choose(entry, menu)}
          close={() => ask(null)}
        />
      )}
      {placing && (
        <PlaceOf
          placing={placing}
          groups={placing.isOfTicked ? full : groups}
          here={placing.isOfTicked ? fullHere : own}
          pick={(group, end) => {
            place(null)
            forget()
            last.current = { in: showsGroups ? 'groups' : 'lines', at: Math.max(0, showsGroups ? 0 : lineOf(placing.channels[0]!)), part: '.open' }
            pick({ ...placing, group, end })
          }}
          isThere={(group) => groups.some(({ id, channels }) => id === group && channels.some(({ id }) => !placing.channels.includes(id)))}
          carryOut={(gesture) => {
            place(null)
            return carryOut({ ...gesture, profile: profile.id }, placing.isOfTicked)
          }}
          name={(naming) => {
            place(null)
            name(naming)
          }}
          close={() => place(null)}
        />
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
          title={playing === 'ticked' ? manyTitle : playing.channel.name}
          channels={playing === 'ticked' ? channels : [playing.channel.id]}
          playlists={list.playlists}
          choose={(playlist) => {
            chooseOf(null)
            if (playing === 'ticked') void carryOut({ ...all, many: lackedBy(playlist, channels), does: 'addToPlaylist', playlist })
            else void make({ does: 'addToPlaylist', playlist, of: playing, profile: profile.id })
          }}
          make={() => {
            chooseOf(null)
            playing === 'ticked' ? nameNewForTicked() : nameNewPlaylist(playing)
          }}
          close={() => chooseOf(null)}
        />
      )}
    </>
  )
}

type Placing = { title: string; channels: string[]; isOfTicked: boolean }
type Placed = {
  placing: Placing
  groups: ShownGroup[]
  here: ShownGroup | null
  carryOut(gesture: OfSeveral): Promise<unknown>
  /** For a channel of that group to be touched, which there is when it `isThere`. */
  pick(group: string, end: 'before' | 'after'): void
  isThere(group: string): boolean
  name(naming: { question: NameQuestion; save(name: string | null): void }): void
  close(): void
}
type OfSeveral = WithoutProfile<Extract<Asked, { many: unknown }>>
type WithoutProfile<Its> = Its extends unknown ? Omit<Its, 'profile'> : never

/** Where channels are to go, and what is asked for it. */
function PlaceOf({ placing: { title, channels }, groups, here, carryOut, pick, isThere, name, close }: Placed) {
  const places = placesOf(channels, groups, here)
  const alone = places.length === 1 && isThere(places[0]!.group.id) ? places[0]!.group.id : null
  return (
    <MoveSheet
      title={title}
      channels={channels}
      places={places}
      groups={groups}
      here={here}
      put={(end) => {
        const moved = places.filter((its) => !isWhole(its))
        void carryOut({ does: 'toEnd', end, many: moved.flatMap((its) => its.channels), places: moved.map((its) => ({ ...its, ...endOf(its, end) })) })
      }}
      pick={alone === null ? null : (end) => pick(alone, end)}
      add={(group) => void carryOut({ does: 'addToGroup', group, many: missingIn(group, channels) })}
      make={() => name({ question: newGroup(null, groups, title), save: (given) => void carryOut({ does: 'newGroup', name: given!, many: channels }) })}
      remove={() => void carryOut({ does: 'removeFromGroup', group: here!, many: channels })}
      close={close}
    />
  )
}

/** What can be done with the list as it is looked at, under the thumb. */
const Thumb = ({ actions }: { actions: BarAction[] }) => (
  <div class="thumb does" role="group" aria-label={text('site_list_display')}>
    {actions.map(({ name, icon, act }) => (
      <button key={name} type="button" onClick={act}>
        {icon}
        <span>{name}</span>
      </button>
    ))}
  </div>
)

/** What `by` is called, but for what nobody can name. */
const namesOf = (by: string[], { lines }: WholeList): string[] => by.flatMap((id) => lines.get(id) ?? []).map(titleOfItem)

/** All that was hidden, the last one first: the channels where they would show, and the rest. */
function byDate({ byDate: all, off }: WholeList, lineOf: (channel: ShownChannel, isElsewhere: boolean) => Line): AnyLine[] {
  const counts = new Map<string, number>()
  for (const { by } of off.values()) for (const id of by) counts.set(id, (counts.get(id) ?? 0) + 1)
  return all.map(({ line, at, channel }) => (channel ? { ...lineOf(channel, true), at } : { item: line, at, count: counts.get(line.id) ?? 0 }))
}

const topOf = (filter: Filter, group: string) => `${filter} ${group}`
/** How far each page of the list was scrolled: whoever comes back to one finds it as it was. */
const tops = new Map<string, number>()

/** Null when it is not the list that is there. */
function useTop(page: string | null): void {
  useLayoutEffect(() => {
    const main = document.querySelector('main')
    if (!main || page === null) return
    main.scrollTop = tops.get(page) ?? 0
    const keep = () => void tops.set(page, main.scrollTop)
    main.addEventListener('scroll', keep, { passive: true })
    return () => main.removeEventListener('scroll', keep)
  }, [page])
}

const byName = (channels: ShownChannel[]): ShownChannel[] => {
  const { compare } = new Intl.Collator(language.value, { numeric: true, sensitivity: 'base' })
  return [...channels].sort((one, other) => compare(one.name, other.name))
}

/** What a menu is of in the list as it is now: null when it is gone, or not in that group any more, and its menu with it. */
function of({ group, channel }: { group: string; channel?: string }, groups: ShownGroup[]): MenuOf | null {
  const its = groups.find(({ id }) => id === group)
  if (!its || channel === undefined) return its ? { group: its } : null
  const line = its.channels.find(({ id }) => id === channel)
  return line ? { group: its, channel: line } : null
}

const Notice = ({ name, state }: { name: string; state: Exclude<SourceState, 'ready'> }) => (
  <div class="card">
    <b>{text(`site_source_${state}`, name)}</b>
    <small>{text(`site_source_${state}_how`)}</small>
  </div>
)
