import { useEffect, useMemo, useRef, useState } from 'preact/hooks'
import { language, moment, number, plural, text } from '../language.ts'
import { isHeld } from '../profiles/lock.ts'
import type { KnownProfile } from '../shared/shared.mjs'
import { countryTitle, themeTitle } from './names.ts'
import { effectiveList } from './effective-list.ts'
import { indexesOnDisk } from './kept-indexes.ts'
import { profilesOf, readNews, type Moved, type SourceNews } from './news.ts'
import { areLinesTheSame } from './qualities.ts'
import { ToldLast, unchanged, useLast } from './told.tsx'
import { WithList, type Listed, type MakeOn } from './vault-list.tsx'
import { WithProfile } from './with-profile.tsx'

/** The channels that came and went since the user was told last, to be kept or hidden together. */
export const News = () => <WithList>{(listed, makeOn) => <OfVault {...listed} makeOn={makeOn} />}</WithList>

type Given = Listed & { makeOn: MakeOn }

function OfVault(listed: Given) {
  const { overlay, read } = listed
  // What the storage has not given yet is still to be compared.
  if (read.sources.length < overlay.sources.length) return <Receiving />
  return (
    <WithProfile overlay={overlay} none={text('site_profiles_none')}>
      {(profile) => <OfProfile key={profile.id} {...listed} profile={profile} />}
    </WithProfile>
  )
}

const Receiving = () => <p class="hint">{text('site_list_receiving')}</p>

function OfProfile(listed: Given & { profile: KnownProfile }) {
  const { overlay, read, vault, profile } = listed
  const [news, setNews] = useState<SourceNews[] | null>(null)
  const [isAnswered, setAnswered] = useState(false)
  /** How many answers were given, or taken back: what was read before the last one is not what is known. */
  const answers = useRef(0)
  const digests = overlay.sources.map(({ index }) => index?.digest).join()
  useEffect(() => {
    let isLeft = false
    const look = async (): Promise<void> => {
      const before = answers.current
      const found = await readNews(overlay, profile.id).catch(() => [])
      if (isLeft) return
      if (before !== answers.current) return look()
      // Known since they were answered for, they stay in sight until something else comes.
      if (found.length === 0) return setNews((shown) => (answers.current > 0 && shown ? shown : []))
      setNews(found)
      setAnswered(false)
    }
    void look()
    return () => {
      isLeft = true
    }
  }, [digests, read])
  if (!news) return <Receiving />
  if (news.length === 0) return <p class="hint">{text('site_news_none')}</p>
  const answer = async (isKnown: boolean) => {
    answers.current++
    for (const { id, now, known } of news) await indexesOnDisk.know(vault.identifier, id, profile.id, isKnown ? now : known, profilesOf(overlay))
    answers.current++
    setAnswered(isKnown)
  }
  return <Told {...listed} news={news} isAnswered={isAnswered} answer={answer} />
}

type Shown = Given & { profile: KnownProfile; news: SourceNews[]; isAnswered: boolean; /** Says that the profile knows them, or takes that back. */ answer(isKnown: boolean): Promise<void> }

function Told({ overlay, read, makeOn, profile, news, isAnswered, answer }: Shown) {
  const { told, tell, takeBack, forget } = useLast()
  const start = useRef<HTMLParagraphElement>(null)
  const [arrived, gone] = useMemo(() => [news.flatMap((its) => its.arrived), news.flatMap((its) => its.gone)], [news])
  /** Each quality that shows, with its line. */
  const lines = useMemo(() => new Map(effectiveList(overlay, profile.id, read).groups.flatMap(({ channels }) => channels.flatMap((line) => [line.id, ...line.qualities].map((id) => [id, line] as const)))), [overlay, profile.id, read])
  // Hiding a line hides all of its qualities: one that was there before is not to go with those that came.
  const toHide = useMemo(() => {
    const came = new Set(arrived.map(({ id }) => id))
    const its = arrived.flatMap(({ id }) => lines.get(id) ?? [])
    return new Set(its.filter(({ id, qualities }) => [id, ...qualities].every((quality) => came.has(quality))).map(({ id }) => id))
  }, [arrived, lines])
  const saidOf = (id: string) => {
    const line = lines.get(id)
    if (!line) return text('site_news_hidden')
    return toHide.has(line.id) ? null : text('site_news_quality')
  }
  const keep = () => {
    start.current?.focus()
    void tell(async () => {
      await answer(true)
      return { words: () => text(arrived.length > 0 ? 'site_news_kept' : 'site_news_seen'), undo: () => answer(false).then(() => true) }
    })
  }
  const hideAll = () => {
    start.current?.focus()
    void tell(async () => {
      const lines = [...toHide]
      const count = lines.length
      const undo = await makeOn(profile.id, (gestures, state) => (areLinesTheSame(lines, profile.id, read.delivered, overlay, state) ? (gestures.hide(lines) ?? null) : null))
      if (!undo) return unchanged
      await answer(true)
      const shownAgain = async () => {
        const end = await undo()
        if (end) await answer(false)
        return end
      }
      return { words: () => plural('batch_channels_hidden', count), undo: isHeld(overlay, profile.id) ? null : shownAgain }
    })
  }
  return (
    <>
      <p ref={start} class="hint" tabIndex={-1}>
        {[...(arrived.length > 0 ? [`${text('site_news_arrived')} · ${number(arrived.length)}`] : []), ...(gone.length > 0 ? [`${text('site_news_gone')} · ${number(gone.length)}`] : [])].join(' — ')}
      </p>
      {news.map(({ id, name, now, known }) => (
        <div key={id} class="card">
          <b class="name">{name}</b>
          <small>{text('site_list_changed_at', moment(new Date(now.place.madeAt), new Date()))}</small>
          <small>{text('site_news_since', moment(new Date(known.place.madeAt), new Date()))}</small>
        </div>
      ))}
      {!isAnswered && (
        <>
          <div class="pair">
            {toHide.size > 0 && (
              <button type="button" class="secondary" onClick={hideAll}>
                {text('site_news_hide')}
              </button>
            )}
            <button type="button" class="secondary" onClick={keep}>
              {text(arrived.length > 0 ? 'site_news_keep' : 'site_news_seen')}
            </button>
          </div>
          {toHide.size > 0 && <p class="hint">{text('site_news_about')}</p>}
        </>
      )}
      <Channels name="site_news_arrived" all={arrived} saidOf={saidOf} />
      <Channels name="site_news_gone" all={gone} saidOf={() => null} />
      <ToldLast
        told={told}
        forget={forget}
        takeBack={() => {
          // Its button goes away under the focus.
          start.current?.focus()
          takeBack()
        }}
      />
    </>
  )
}

/** More than anybody reads. */
const most = 100

function Channels({ name, all, saidOf }: { name: 'site_news_arrived' | 'site_news_gone'; all: Moved[]; saidOf(id: string): string | null }) {
  const drawn = useMemo(
    () => all.slice(0, most).map(({ id, name, country, theme }) => ({ id, name, about: [country && countryTitle(country), theme && themeTitle(theme)].filter(Boolean).join(' · ') })),
    [all, language.value],
  )
  if (all.length === 0) return null
  return (
    <section aria-labelledby={name}>
      <h2 id={name}>{`${text(name)} · ${number(all.length)}`}</h2>
      <ul class="found">
        {drawn.map(({ id, name, about }) => (
          <li key={id} class="row">
            <span>
              <b>{name}</b>
              <small>{[saidOf(id), about].filter(Boolean).join(' · ')}</small>
            </span>
          </li>
        ))}
      </ul>
      {all.length > most && <p class="hint">{plural('site_news_rest', all.length - most)}</p>}
    </section>
  )
}
