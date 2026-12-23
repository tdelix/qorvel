import { useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { language, text } from '../language.ts'
import type { TextValues } from '../texts/index.ts'
import type { ShownChannel, ShownGroup } from '../shared/shared.mjs'

// The heights the styles give, in `rem` as all that follows, for them to grow with the text: the place of a line is known without drawing those before it.
const rowHeight = 3.75
const headingHeight = 2.75
/** What is drawn above and below the screen, for a fast scroll not to show an empty page. */
const margin = 37.5
/** The lines are looked at again every so many, no more. */
const step = 18.75

type Section = { group: ShownGroup; title: string; top: number }

/** What `goTo` finds the heading of a group by. */
const headingOf = (index: number) => `group-${index}`

/** Brings the group of this place in the list under what stays at the top, and has whoever reads the page aloud go on from there. */
export function goTo(index: number): void {
  const heading = document.getElementById(headingOf(index))
  heading?.scrollIntoView()
  heading?.focus({ preventScroll: true })
}

/** Goes back to the first group, when the list is scrolled past it. */
export function showStart(): void {
  const first = document.getElementById(headingOf(0))
  const main = first?.closest('main')
  if (first && main && first.getBoundingClientRect().top < main.getBoundingClientRect().top) first.scrollIntoView()
}

/** The list as the TV has it. Every heading is in the page, for whoever goes from one to the next; the lines are those near the screen alone. */
export function ChannelList({ groups, showsNumbers }: { groups: ShownGroup[]; showsNumbers: boolean }) {
  const area = useRef<HTMLDivElement>(null)
  const [view, setView] = useState({ from: 0, to: 0 })
  const { sections, height } = useMemo(() => placed(groups), [groups, language.value])

  useLayoutEffect(() => {
    const main = area.current?.closest('main')
    if (!main) return
    const look = () => {
      const rem = parseFloat(getComputedStyle(document.documentElement).fontSize)
      const above = (main.getBoundingClientRect().top - area.current!.getBoundingClientRect().top) / rem
      const from = Math.floor((above - margin) / step) * step
      const to = Math.ceil((above + main.clientHeight / rem + margin) / step) * step
      setView((before) => (before.from === from && before.to === to ? before : { from, to }))
    }
    look()
    main.addEventListener('scroll', look, { passive: true })
    const resized = new ResizeObserver(look)
    resized.observe(main)
    // Its height follows the size of the texts.
    resized.observe(area.current!)
    return () => {
      main.removeEventListener('scroll', look)
      resized.disconnect()
    }
  }, [])

  return (
    // Its lines cannot have the focus yet: without it, a keyboard could not scroll them.
    <div ref={area} class="channels" role="region" aria-label={text('nav_list')} tabIndex={0} style={{ height: `${height}rem` }}>
      {sections.map((section, index) => {
        const inside = section.group.channels.length
        const at = (edge: number) => Math.min(inside, Math.max(0, Math.floor((edge - section.top - headingHeight) / rowHeight)))
        return <Group key={section.group.id} section={section} name={headingOf(index)} first={at(view.from)} last={at(view.to + rowHeight)} showsNumbers={showsNumbers} />
      })}
    </div>
  )
}

function placed(groups: ShownGroup[]): { sections: Section[]; height: number } {
  let top = 0
  const sections = groups.map((group) => {
    const section = { group, title: titleOf(group), top }
    top += headingHeight + Math.max(1, group.channels.length) * rowHeight
    return section
  })
  return { sections, height: top }
}

/** A group far from the screen is given the same lines, none, again and again: nothing of it is drawn anew. */
function Group({ section, name, first, last, showsNumbers }: { section: Section; name: string; first: number; last: number; showsNumbers: boolean }) {
  return useMemo(() => {
    const { group, title, top } = section
    return (
      <section style={{ top: `${top}rem` }}>
        <h2 id={name} tabIndex={-1}>
          {title}
        </h2>
        {group.channels.length === 0 ? (
          <p class="hint">{text('list_group_empty')}</p>
        ) : (
          last > first && (
            <ul role="list" style={{ paddingTop: `${first * rowHeight}rem` }}>
              {group.channels.slice(first, last).map((channel, index) => (
                <Line key={channel.id} channel={channel} place={first + index + 1} of={group.channels.length} showsNumbers={showsNumbers} />
              ))}
            </ul>
          )
        )}
      </section>
    )
  }, [section, name, first, last, showsNumbers])
}

function Line({ channel, place, of, showsNumbers }: { channel: ShownChannel; place: number; of: number; showsNumbers: boolean }) {
  const { name, number, qualities } = channel
  const quality = channel.quality ?? channel.mark
  return (
    <li class="row" aria-setsize={of} aria-posinset={place}>
      <i aria-hidden="true">{initials(name)}</i>
      <span>
        <b>{showsNumbers ? `${number} · ${name}` : name}</b>
        {quality && <small>{qualities.length > 1 ? text('channel_quality_and_count', quality, `${qualities.length}`) : quality}</small>}
      </span>
    </li>
  )
}

/** What stands for the logo, which the index does not have: the first letters of two words. */
const initials = (name: string): string =>
  (name.match(/[\p{L}\p{N}]+/gu) ?? [])
    .slice(0, 2)
    .map((word) => [...word][0])
    .join('')
    .toUpperCase()

const themes: Record<string, keyof TextValues> = {
  sport: 'theme_sport',
  news: 'theme_news',
  kids: 'theme_kids',
  movies: 'theme_movies',
  music: 'theme_music',
  documentary: 'theme_documentary',
  general: 'theme_general',
  entertainment: 'theme_entertainment',
  series: 'theme_series',
  religion: 'theme_religion',
  radio: 'theme_radio',
  regional: 'theme_regional',
  vod_entertainment: 'theme_vod_entertainment',
  vod_kids: 'theme_vod_kids',
  pluto_tv: 'theme_pluto_tv',
  samsung_tv_plus: 'theme_samsung_tv_plus',
  rakuten_tv: 'theme_rakuten_tv',
  tf1_plus: 'theme_tf1_plus',
  molotov: 'theme_molotov',
  m6_plus: 'theme_m6_plus',
}
const themeTitle = (code: string | null): string => text(code !== null && Object.hasOwn(themes, code) ? (themes[code] as 'theme_other') : 'theme_other')

/** Two letters: anything else is a region (`LATAM`), which no language names. */
const countryTitle = (code: string | null): string =>
  code === null ? text('list_country_unknown') : /^[A-Z]{2}$/.test(code) ? (new Intl.DisplayNames(language.value, { type: 'region', fallback: 'code' }).of(code) ?? code) : code

/** As the TV names it: by what the user or the provider called it, or by what it holds. */
export function titleOf({ grouping, id, name, channels }: ShownGroup): string {
  if (name) return name
  const { country = null, theme = null } = channels[0] ?? {}
  if (grouping === 'country') return countryTitle(country)
  if (grouping === 'theme') return themeTitle(theme)
  if (grouping === 'country_theme') return `${countryTitle(country)} · ${themeTitle(theme)}`
  return id === 'favorites' ? text('list_favourites') : id
}
