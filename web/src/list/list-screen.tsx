import { useLayoutEffect, useMemo, useRef, useState } from 'preact/hooks'
import { Chevron } from '../icons.tsx'
import { language, text } from '../language.ts'
import type { KnownProfile, Overlay, ShownGroup, Source } from '../shared/shared.mjs'
import { ChannelList, goTo, showStart, titleOf } from './channel-list.tsx'
import { effectiveList, rankings, type ListedSource, type Ranking, type SourceState } from './effective-list.ts'
import { keepProfile, keepRanking, profileToOpen, rankingHere } from './profile-choice.ts'

type Listed = {
  overlay: Overlay
  read: { sources: ListedSource[]; delivered: Source[] }
  /** Whether something that the other devices wrote is known not to be here. */
  isMissing: boolean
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

function ProfileList({ overlay, read, isMissing, profile, takesFocus, change }: Listed & { profile: KnownProfile; takesFocus: boolean; change: (() => void) | null }) {
  const changing = useRef<HTMLButtonElement>(null)
  useLayoutEffect(() => {
    if (takesFocus) changing.current?.focus()
  }, [])
  const list = useMemo(() => effectiveList(overlay, profile.id, read), [overlay, profile.id, read])
  const [chosen, choose] = useState(() => rankingHere(profile.id))
  const ranking = chosen ?? list.ranking
  const groups = useMemo(() => list.groupsBy(ranking), [list, ranking])
  const others = list.sources.filter(({ state }) => state !== 'ready')
  return (
    <>
      {change && (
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
      {groups.length === 0 ? (
        others.length === 0 && <p class="hint">{text('list_empty')}</p>
      ) : (
        <>
          <Head
            groups={groups}
            ranking={ranking}
            rank={(next) => {
              keepRanking(profile.id, next)
              choose(next)
            }}
          />
          <ChannelList groups={groups} showsNumbers={list.showsNumbers} />
        </>
      )}
    </>
  )
}

const rankingNames = { country: 'list_rank_country', theme: 'list_rank_theme', country_theme: 'list_rank_country_theme' } as const satisfies Record<Ranking, string>

/** What stays at the top: how the list is ranked, and a way to each of its headings but those of the user's own groups, which come first. */
function Head({ groups, ranking, rank }: { groups: ShownGroup[]; ranking: Ranking; rank(ranking: Ranking): void }) {
  const jumps = useRef<HTMLDivElement>(null)
  const titles = useMemo(() => groups.map((group, index) => ({ index, title: titleOf(group), isOwn: (group.grouping ?? null) === null })).filter(({ isOwn }) => !isOwn), [groups, language.value])
  const head = useRef<HTMLDivElement>(null)
  // A heading that is gone to stops under the head, and so does what takes the focus.
  useLayoutEffect(() => {
    const main = head.current?.closest('main')
    if (!main) return
    const fit = () => void (main.style.scrollPaddingTop = `${head.current?.offsetHeight ?? 0}px`)
    fit()
    const resized = new ResizeObserver(fit)
    resized.observe(head.current!)
    return () => {
      resized.disconnect()
      main.style.scrollPaddingTop = ''
    }
  }, [])
  const drawn = useRef(ranking)
  // Another ranking has other headings: from the first one.
  useLayoutEffect(() => {
    if (drawn.current === ranking) return
    drawn.current = ranking
    if (jumps.current) jumps.current.scrollLeft = 0
    showStart()
  }, [ranking])
  return (
    <div ref={head} class="list-head">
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
    </div>
  )
}

const Notice = ({ name, state }: { name: string; state: Exclude<SourceState, 'ready'> }) => (
  <div class="card">
    <b>{text(`site_source_${state}`, name)}</b>
    <small>{text(`site_source_${state}_how`)}</small>
  </div>
)
