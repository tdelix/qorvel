import { useLayoutEffect, useMemo, useRef } from 'preact/hooks'
import adultWords from '../../../core/dictionaries/adult.json'
import { number, text } from '../language.ts'
import { countryTitle, themeTitle } from '../list/channel-list.tsx'
import { isOfChild } from '../list/item-menu.ts'
import { ToldLast, unchanged, useLast } from '../list/told.tsx'
import { WithList, type Listed, type MakeOn } from '../list/vault-list.tsx'
import { WithProfile } from '../list/with-profile.tsx'
import { AdultWords, type HiddenLine, type KnownProfile } from '../shared/shared.mjs'

/** What the open profile hid, for it to be shown again. */
export const HiddenItems = () => (
  <WithList>
    {(listed, makeOn) => (
      <WithProfile profiles={listed.overlay.profiles} none={text('hidden_items_none')}>
        {(profile, isAlone) => <HiddenList key={profile.id} {...listed} makeOn={makeOn} profile={profile} isAlone={isAlone} />}
      </WithProfile>
    )}
  </WithList>
)

type Here = Listed & { makeOn: MakeOn }

const adults = new AdultWords(adultWords.words, adultWords.stems, adultWords.exceptions)

function HiddenList({ overlay, read, isMissing, makeOn, profile, isAlone }: Here & { profile: KnownProfile; isAlone: boolean }) {
  const lines = useMemo(() => overlay.hidden(profile.id, read.delivered, adults), [overlay, profile.id, read])
  const isChild = useMemo(() => isOfChild(overlay, profile.id), [overlay, profile.id])
  const { told, tell, takeBack, forget, isMaking } = useLast()
  const none = useRef<HTMLParagraphElement>(null)
  const list = useRef<HTMLUListElement>(null)
  /** Where the last gesture was made, by its place: the line itself goes away. */
  const place = useRef(0)
  const wasMaking = useRef(false)
  const goOn = () => {
    const buttons = list.current?.querySelectorAll('button')
    const next = buttons?.[Math.min(place.current, buttons.length - 1)] ?? none.current
    next?.focus()
  }
  useLayoutEffect(() => {
    // What had the focus went away with the gesture.
    if (wasMaking.current && document.activeElement === document.body) goOn()
    wasMaking.current = isMaking
  }, [lines, isMaking])
  const show = (line: HiddenLine, at: number) => {
    place.current = at
    void tell(async () => {
      const undo = await makeOn(profile.id, (gestures) => gestures.show([line.id]))
      return undo ? { words: () => text('organize_shown_again', titleOf(line)), undo } : unchanged
    })
  }
  return (
    <>
      <div role="status">{isMissing && <p class="card">{text('vault_missing')}</p>}</div>
      {!isAlone && <p class="hint">{profile.name}</p>}
      {lines.length === 0 ? (
        <p ref={none} class="hint" tabIndex={-1}>
          {text('hidden_items_none')}
        </p>
      ) : (
        <>
          {isChild && <p class="hint">{text('site_hidden_child')}</p>}
          <ul ref={list} class="hidden">
            {lines.map((line, at) => (
              <li key={line.id} class="row">
                <span id={`hidden-${at}`}>
                  <b>{titleOf(line)}</b>
                  <small>{aboutOf(line)}</small>
                </span>
                {!isChild && (
                  <button id={`show-${at}`} type="button" aria-labelledby={`show-${at} hidden-${at}`} onClick={() => show(line, at)}>
                    {text('site_hidden_show')}
                  </button>
                )}
              </li>
            ))}
          </ul>
        </>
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

/** As the TV names it; one that nobody knows the name of says so, never by its identifier. */
function titleOf({ kind, name = null, country = null, theme = null }: HiddenLine): string {
  if (kind === 'country') return countryTitle(country)
  if (kind === 'theme') return themeTitle(theme)
  if (kind === 'country_theme') return `${countryTitle(country)} · ${themeTitle(theme)}`
  return name || text(kind === 'channel' ? 'playlist_missing_unnamed' : 'site_hidden_unnamed')
}

const kinds: Record<string, 'hidden_items_channel' | 'hidden_items_group' | 'hidden_items_country' | 'hidden_items_theme' | 'rail_movies' | 'rail_series'> = {
  channel: 'hidden_items_channel',
  group: 'hidden_items_group',
  country_theme: 'hidden_items_group',
  country: 'hidden_items_country',
  theme: 'hidden_items_theme',
  movies: 'rail_movies',
  series: 'rail_series',
}

function aboutOf({ kind, qualities, gone }: HiddenLine): string {
  const its = text(kinds[kind]!)
  if (gone) return `${its} · ${text('playlist_missing')}`
  return qualities > 1 ? text('channel_quality_and_count', its, number(qualities)) : its
}
