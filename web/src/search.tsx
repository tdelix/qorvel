import { signal } from '@preact/signals'
import type { ComponentChildren, RefObject } from 'preact'
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { itemsToFind } from './hidden/found.ts'
import { hiddenLines } from './hidden/hidden-lines.ts'
import { ItemsToShow, type ItemToShow, type OfProfile } from './hidden/items-to-show.tsx'
import { Chevron, Cross } from './icons.tsx'
import { Jumps } from './jumps.tsx'
import { language, number, plural, text } from './language.ts'
import { effectiveList } from './list/effective-list.ts'
import { isOfChild } from './list/item-menu.ts'
import { Top } from './list/edges.tsx'
import { rankingHere } from './list/profile-choice.ts'
import { WithList } from './list/vault-list.tsx'
import { WithProfile } from './list/with-profile.tsx'
import { closeSearch, isOpenedFromSearch, openSearch, screen } from './navigation.ts'
import { isHeld, isOpened } from './profiles/lock.ts'
import { channelsToFind, Finder, groupsToFind, kinds, playlistsToFind, settingsToFind, type Kind, type Place, type ToFind } from './search-places.ts'
import { queryOf } from './shared/shared.mjs'
import { inSlices } from './slices.ts'
import { theme } from './theme.ts'

const query = signal('')
let bar: HTMLFormElement | null = null
let field: HTMLInputElement | null = null
/** The place that was opened last: whoever comes back goes on from there. */
let opened: string | null = null

/** Opens the search from a tap, with what was typed when it is from a place that was found. */
export function search(): void {
  if (screen.value !== 'search') {
    if (!isOpenedFromSearch()) query.value = ''
    opened = null
  }
  openSearch()
  // Drawing waits for the tap to be over, and by then a phone no longer opens its keyboard for the field.
  if (bar) bar.hidden = false
  field?.focus()
}

/** The field, always in the page and hidden while the search is closed, so that a tap can reach it at once. */
export function SearchBar() {
  return (
    <form
      ref={(element) => {
        bar = element
      }}
      class="search"
      role="search"
      hidden={screen.value !== 'search'}
      onSubmit={(event) => {
        event.preventDefault()
        field?.blur()
      }}
    >
      <input
        ref={(element) => {
          field = element
        }}
        type="search"
        enterkeyhint="search"
        autocomplete="off"
        aria-label={text('nav_search')}
        placeholder={text('search_field')}
        value={query.value}
        onInput={(event) => {
          query.value = event.currentTarget.value
        }}
      />
      <button type="button" class="round" aria-label={text('search_close')} onClick={closeSearch}>
        <Cross />
      </button>
    </form>
  )
}

/** All that has a name, shown or not: what shows opens where it is, what the profile hid is shown again from here. */
export const SearchResults = () => (
  <WithList none={<OfSite />}>
    {(listed, makeOn) => (
      <WithProfile overlay={listed.overlay} none={text('search_none')}>
        {(profile, isAlone) => <OfVault key={profile.id} {...listed} makeOn={makeOn} profile={profile} isAlone={isAlone} />}
      </WithProfile>
    )}
  </WithList>
)

type Part = { kind: Kind; its: ToFind<Place> } | { kind: 'hidden'; its: ToFind<ItemToShow> }
type Found = { places: { kind: Kind; all: ToFind<Place>[] }[]; hidden: ToFind<ItemToShow>[] }

const of = (kind: Kind, all: ToFind<Place>[]): Part[] => all.map((its) => ({ kind, its }))

/** A browser that is of no vault has its own settings alone. */
function OfSite() {
  const parts = useParts(() => of('setting', settingsToFind(null)), [language.value, theme.value])
  return <Results {...useFound(parts)} said={useRef(null)} />
}

function OfVault({ overlay, read, makeOn, profile }: OfProfile) {
  const parts = useParts(
    function* (): Generator<Part | null> {
      const isChild = isOfChild(overlay, profile.id)
      yield* of('setting', settingsToFind({ isChild: isHeld(overlay, profile.id) }))
      const list = effectiveList(overlay, profile.id, read)
      yield null
      const ranking = rankingHere(profile.id) ?? list.ranking
      const groups = groupsToFind(list, ranking)
      for (const kind of ['country', 'theme', 'group'] as const) yield* of(kind, groups[kind])
      yield* of('playlist', playlistsToFind(list))
      for (const its of channelsToFind(list, ranking)) yield { kind: 'channel', its }
      const hidden = hiddenLines(overlay, profile.id, read)
      yield null
      // As on the TV, a child is told no name of what a group takes away from it, but for what is in its own lists.
      const told = isChild ? new Set(list.playlists.flatMap(({ channels }) => channels.map(({ channel }) => channel))) : null
      for (const its of itemsToFind(overlay, profile.id, read, hidden, told)) yield its && { kind: 'hidden', its }
    },
    [overlay, profile.id, read, language.value, theme.value, isOpened.value],
  )
  const { found, isUnderWay } = useFound(parts)
  const hidden = useMemo(() => found?.hidden.slice(0, most).map(({ item }) => item()) ?? [], [found, language.value])
  const said = useRef<HTMLParagraphElement>(null)
  return (
    <Results found={found} isUnderWay={isUnderWay} said={said}>
      {found && found.hidden.length > 0 && <Heading name="hidden" count={found.hidden.length} />}
      <ItemsToShow overlay={overlay} makeOn={makeOn} profile={profile} items={hidden} rest={said} />
      {found && found.hidden.length > most && <Rest />}
    </Results>
  )
}

/** All that can be found, null until it was read: where `read` gives null, the page may answer. When it is read again, what it was stays meanwhile. */
function useParts(read: () => Iterable<Part | null>, inputs: unknown[]): Part[] | null {
  const [parts, setParts] = useState<Part[] | null>(null)
  useEffect(() => {
    let isLeft = false
    // The screen is drawn first: the first letter is not to wait for a long list.
    const start = setTimeout(async () => {
      const all: Part[] = []
      if (await inSlices(read(), (part) => part && all.push(part), () => isLeft)) setParts(all)
    })
    return () => {
      isLeft = true
      clearTimeout(start)
    }
  }, inputs)
  return parts
}

/** What `parts` has of what is typed, null when nothing is, or nothing was found yet: what was found before stays meanwhile. */
function useFound(parts: Part[] | null): { found: Found | null; isUnderWay: boolean } {
  const typed = query.value
  const asked = useMemo(() => queryOf(typed) ?? null, [typed])
  const [last, setLast] = useState<{ found: Found; asked: typeof asked; parts: Part[] } | null>(null)
  useEffect(() => {
    // Nothing of it is to come back with the next letter.
    if (!asked) setLast(null)
    if (!asked || !parts) return
    let isLeft = false
    const places = new Map(kinds.map((kind) => [kind, new Finder<Place>(asked)]))
    const hidden = new Finder<ItemToShow>(asked)
    const look = (part: Part) => (part.kind === 'hidden' ? hidden.look(part.its) : places.get(part.kind)!.look(part.its))
    void inSlices(parts, look, () => isLeft).then((isWhole) => {
      if (!isWhole) return
      const all = [...places].map(([kind, finder]) => ({ kind, all: finder.found() })).filter(({ all }) => all.length > 0)
      setLast({ found: { places: all, hidden: hidden.found() }, asked, parts })
    })
    return () => {
      isLeft = true
    }
  }, [asked, parts])
  return { found: asked && last ? last.found : null, isUnderWay: asked !== null && (last?.asked !== asked || last.parts !== parts) }
}

/** More of a kind than anybody reads. */
const most = 50

const titles = {
  country: 'site_search_countries',
  theme: 'site_search_themes',
  group: 'site_search_groups',
  playlist: 'site_playlists',
  setting: 'settings_title',
  channel: 'site_search_channels',
  hidden: 'hidden_items_title',
} as const
type Titled = keyof typeof titles

const headingOf = (kind: Titled) => `found-${kind}`
const titleOf = (kind: Titled, count: number) => `${text(titles[kind])} · ${number(count)}`

const Heading = ({ name, count }: { name: Titled; count: number }) => (
  <h2 id={headingOf(name)} tabIndex={-1}>
    {titleOf(name, count)}
  </h2>
)
const Rest = () => <p class="hint">{text('site_search_hidden_more', most)}</p>

function goTo(kind: Titled): void {
  const heading = document.getElementById(headingOf(kind))
  heading?.scrollIntoView()
  heading?.focus({ preventScroll: true })
}

type Shown = { found: Found | null; isUnderWay: boolean; said: RefObject<HTMLParagraphElement | null>; children?: ComponentChildren }

/** `children` are what was found of what does not show, `said` how many there are of all. */
function Results({ found, isUnderWay, said, children }: Shown) {
  const area = useRef<HTMLDivElement>(null)
  const drawn = useMemo(() => found?.places.map(({ kind, all }) => ({ kind, count: all.length, places: all.slice(0, most).map(({ item }) => item()) })) ?? [], [found, language.value, theme.value])
  const counts: { kind: Titled; count: number }[] = [...drawn, ...(found && found.hidden.length > 0 ? [{ kind: 'hidden' as const, count: found.hidden.length }] : [])]
  const all = counts.reduce((sum, { count }) => sum + count, 0)
  useLayoutEffect(() => {
    if (opened === null || !found) return
    const line = [...area.current!.querySelectorAll('a')].find(({ dataset }) => dataset['place'] === opened)
    opened = null
    // Whoever types already goes on.
    if (document.activeElement === field) return
    line?.scrollIntoView({ block: 'center' })
    line?.focus({ preventScroll: true })
  }, [found])
  return (
    <div ref={area}>
      {counts.length > 1 && (
        <Top>
          <Jumps to={counts.map(({ kind, count }) => ({ key: kind, title: titleOf(kind, count), go: () => goTo(kind) }))} />
        </Top>
      )}
      <p ref={said} class="hint" role="status" tabIndex={-1}>
        {found && all > 0 ? plural('site_search_found', all) : isUnderWay ? text('site_search_under_way') : found && text('search_none')}
      </p>
      {drawn.map(({ kind, count, places }) => (
        <section key={kind} aria-labelledby={headingOf(kind)}>
          <Heading name={kind} count={count} />
          <ul class="found">
            {places.map(({ id, title, about, to, open }) => (
              <li key={id}>
                <a
                  class="row"
                  href={to}
                  data-place={`${kind} ${id}`}
                  onClick={(event) => {
                    event.preventDefault()
                    opened = `${kind} ${id}`
                    open()
                  }}
                >
                  <span>
                    <b>{title}</b>
                    {about && <small>{about}</small>}
                  </span>
                  <Chevron />
                </a>
              </li>
            ))}
          </ul>
          {count > most && <Rest />}
        </section>
      ))}
      {children}
    </div>
  )
}
