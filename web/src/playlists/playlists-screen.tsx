import { useCallback, useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { randomBytes } from '../crypto/bytes.ts'
import { identifierOf } from '../crypto/identifier.ts'
import { language, text } from '../language.ts'
import { ChannelList, goOnFrom, showSought } from '../list/channel-list.tsx'
import { effectiveList } from '../list/effective-list.ts'
import type { Gesture } from '../list/gesture.ts'
import { HeldBack } from '../profiles/held-back.tsx'
import { isHeld } from '../profiles/lock.ts'
import type { MenuOf } from '../list/item-menu.ts'
import { Top } from '../list/edges.tsx'
import { idsOf, isAsItWas, neighboursOf, type Moving } from '../list/move.ts'
import { MoveBar } from '../list/move-bar.tsx'
import { NameSheet, type NameQuestion } from '../list/name-sheet.tsx'
import { ToldLast, unchanged, useLast } from '../list/told.tsx'
import { WithList, type Listed, type MakeOn } from '../list/vault-list.tsx'
import { WithProfile } from '../list/with-profile.tsx'
import { openToFill } from '../navigation.ts'
import { playlistName, type Gestures, type KnownProfile } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import { asGroups } from './as-groups.ts'
import { firstNumber, newPlaylist, numberTyped, renamePlaylist } from './ask.ts'

/** The playlists of the open profile, each with its channels, to be made and ordered. Channels enter one from the list. */
export const Playlists = () => (
  <WithList>
    {(listed, makeOn) => (
      <WithProfile overlay={listed.overlay} none={text('site_playlists_none')}>
        {(profile) => <OfProfile key={profile.id} {...listed} makeOn={makeOn} profile={profile} />}
      </WithProfile>
    )}
  </WithList>
)

type Here = Listed & { makeOn: MakeOn; profile: KnownProfile }
type Place = { group: number; line: number | null }

function OfProfile({ overlay, read, isMissing, makeOn, profile }: Here) {
  const list = useMemo(() => effectiveList(overlay, profile.id, read), [overlay, profile.id, read])
  const { playlists } = list
  const groups = useMemo(() => asGroups(list), [list, language.value])
  useLayoutEffect(() => showSought(groups), [groups])
  // As on the TV, which asks for the PIN first.
  const isChild = isHeld(overlay, profile.id)
  const { told, tell, takeBack, forget, isMaking } = useLast()
  const [asked, ask] = useState<{ group: string; channel?: string } | null>(null)
  const [naming, name] = useState<{ question: NameQuestion; save(typed: string): void } | null>(null)
  const [moving, move] = useState<{ from: Moving; to: Moving; isSaving: boolean } | null>(null)
  const making = useRef<HTMLButtonElement>(null)
  /** Where the last gesture was made, by its place: what was there may be gone. */
  const place = useRef<Place | null>(null)
  const wasMaking = useRef(false)
  const open = useCallback(({ group, channel }: MenuOf) => ask({ group: group.id, ...(channel && { channel: channel.id }) }), [])
  const goOn = (isToShow = false) => (place.current && groups.length > 0 ? goOnFrom(place.current.group, place.current.line, isToShow) : making.current?.focus())

  const at = asked ? groups.findIndex(({ id }) => id === asked.group) : -1
  const line = asked?.channel === undefined ? null : (groups[at]?.channels.findIndex(({ id }) => id === asked.channel) ?? -1)
  const menu = at >= 0 && line !== -1 ? { playlist: playlists[at]!, channel: line === null ? null : groups[at]!.channels[line]! } : null
  useLayoutEffect(() => {
    // It went away while its menu was open.
    if (asked && !menu) ask(null)
    // What the focus was on went away with the gesture. The list may be read again before it has it: that is not the end of it.
    if (wasMaking.current && !moving && document.activeElement === document.body) goOn()
    wasMaking.current = isMaking
  }, [groups, isMaking])
  const wasMoving = useRef(false)
  useLayoutEffect(() => {
    if (wasMoving.current && !moving) goOn(true)
    wasMoving.current = moving !== null
  }, [moving])

  const carryOut = (words: () => string, make: (gestures: Gestures) => Gesture | null | undefined): Promise<void> =>
    tell(async () => {
      const undo = await makeOn(profile.id, (gestures) => make(gestures) ?? null)
      return undo ? { words, undo } : unchanged
    })
  const makeNew = () =>
    name({
      question: newPlaylist(null, playlists),
      save: (typed) => {
        const called = playlistName(typed)
        place.current = { group: playlists.length, line: null }
        void carryOut(
          () => text('organize_playlist_made', called),
          (gestures) => gestures.createPlaylist(identifierOf(randomBytes(16)), called, []),
        )
      },
    })

  const choose = (does: 'fill' | 'rename' | 'number' | 'move' | 'delete' | 'remove') => {
    const { playlist, channel } = menu!
    ask(null)
    place.current = { group: at, line }
    const { id } = playlist
    if (does === 'fill') {
      openToFill(id)
    } else if (does === 'rename') {
      const save = (typed: string) => {
        const called = playlistName(typed)
        if (called === playlist.name) return
        void carryOut(
          () => text('organize_playlist_renamed', called),
          (gestures) => gestures.renamePlaylist(id, called),
        )
      }
      name({ question: renamePlaylist(playlist, playlists), save })
    } else if (does === 'number') {
      const save = (typed: string) => {
        const first = numberTyped(typed)!
        if (first === playlist.firstNumber) return
        void carryOut(
          () => text('organize_playlist_renumbered', `${first}`),
          (gestures) => gestures.numberPlaylist(id, first),
        )
      }
      name({ question: firstNumber(playlist), save })
    } else if (does === 'move') {
      forget()
      const from: Moving = { groups, group: channel ? id : null, items: new Set([channel?.id ?? id]) }
      move({ from, to: from, isSaving: false })
    } else if (does === 'delete') {
      void carryOut(
        () => text('organize_playlist_deleted', playlist.name),
        (gestures) => gestures.deletePlaylist(id),
      )
    } else {
      void carryOut(
        () => text('organize_group_left', playlist.name, channel!.name),
        (gestures) => gestures.removeFromPlaylist(id, [channel!.id]),
      )
    }
  }
  const put = (to: Moving): Promise<void> => {
    const { after, before } = neighboursOf(to)
    const [id] = idsOf(to)
    place.current = to.group === null ? { group: to.groups.findIndex((group) => group.id === id), line: null } : placeIn(to, id!)
    return carryOut(
      () => text('organize_moved'),
      (gestures) => (to.group === null ? gestures.movePlaylist(id!, after, before) : gestures.moveInPlaylist(to.group, [id!], after, before)),
    )
  }
  const saveMove = async () => {
    const { from, to } = moving!
    if (!isAsItWas(from, to)) {
      // The new order stays in sight until the list has it.
      move({ from, to, isSaving: true })
      await put(to)
    }
    move(null)
  }
  const drags = useMemo(() => ({ drop: (_: MenuOf, to: Moving) => put(to) }), [groups])

  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      {moving ? (
        <>
          <Top>
            <MoveBar moving={moving.to} isSaving={moving.isSaving} move={(to) => move({ ...moving, to })} save={() => void saveMove()} cancel={() => move(null)} />
          </Top>
          <ChannelList groups={moving.to.groups} label={text('site_playlists')} empty={text('list_playlist_empty')} showsNumbers={false} open={null} moved={moving.to} />
        </>
      ) : (
        <>
          {isChild ? <HeldBack why="site_playlists_child" /> : <p class="hint">{text(groups.length === 0 ? 'site_playlists_none' : 'site_playlists_fill')}</p>}
          {!isChild && (
            <button ref={making} type="button" class="secondary" onClick={makeNew}>
              {text('menu_new_playlist')}
            </button>
          )}
          {groups.length > 0 && <ChannelList groups={groups} label={text('site_playlists')} empty={text('list_playlist_empty')} showsNumbers={true} open={isChild ? null : open} drags={isChild ? null : drags} />}
        </>
      )}
      {menu && (
        <Sheet title={menu.channel?.name ?? menu.playlist.name} close={() => ask(null)}>
          <div class="menu">
            {menu.channel ? (
              <>
                <Entry label={text('menu_remove_from_playlist')} choose={() => choose('remove')} />
                {menu.playlist.channels.length > 1 && <Entry label={text('menu_move_in_playlist')} choose={() => choose('move')} />}
              </>
            ) : (
              <>
                <Entry label={text('site_fill_menu')} choose={() => choose('fill')} />
                <Entry label={text('menu_rename_playlist')} choose={() => choose('rename')} />
                <Entry label={text('menu_first_number', menu.playlist.firstNumber)} choose={() => choose('number')} />
                {playlists.length > 1 && <Entry label={text('menu_move_playlist')} choose={() => choose('move')} />}
                <Entry label={text('menu_delete_playlist')} choose={() => choose('delete')} />
              </>
            )}
          </div>
        </Sheet>
      )}
      {naming && (
        <NameSheet
          question={naming.question}
          save={(typed) => {
            name(null)
            naming.save(typed!)
          }}
          close={() => name(null)}
        />
      )}
      <ToldLast
        told={told}
        forget={forget}
        takeBack={() => {
          // Its button goes away under the focus.
          goOn()
          takeBack()
        }}
      />
    </>
  )
}

const Entry = ({ label, choose }: { label: string; choose(): void }) => (
  <button type="button" onClick={choose}>
    {label}
  </button>
)

function placeIn({ groups, group }: Moving, channel: string): Place {
  const at = groups.findIndex(({ id }) => id === group)
  return { group: at, line: groups[at]!.channels.findIndex(({ id }) => id === channel) }
}
