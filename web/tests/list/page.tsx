import { render } from 'preact'
import { randomBytes, type Bytes } from '../../src/crypto/bytes.ts'
import { identifierOf, type Identifier } from '../../src/crypto/identifier.ts'
import type { Keyring } from '../../src/crypto/keyring.ts'
import { WrongClock } from '../../src/clock.ts'
import { chooseLanguage, text, type Language } from '../../src/language.ts'
import { written as writtenAll } from '../../src/changes.ts'
import { gestureOf } from '../../src/list/gesture.ts'
import type { Asked } from '../../src/list/item-menu.ts'
import { ListScreen } from '../../src/list/list-screen.tsx'
import type { Act } from '../../src/list/told.tsx'
import { SourceIndexes } from '../../src/list/effective-list.ts'
import { emptyOverlay, FieldWrite, SetAddition, type Overlay } from '../../src/shared/shared.mjs'
import '../../src/styles.css'
import '../../src/theme.ts'
import { firstKeyring, member, start, words } from '../crypto/household.ts'
import { sealIndex } from '../crypto/index-of-source.ts'

// The list in the frame of the site, of invented channels. No screen of the site leads there yet.

const clock = '000000000000001:0000000000:tv'
const [profile, main, second, third] = ['viewer', 'main', 'second', 'third']
const storage = new Map<Identifier, Bytes>()
let keyring: Keyring
let overlay: Overlay
let changes = 1
let isMissing = false
const chosen: (string | null)[][] = []
const asked: object[] = []
let end: 'made' | 'gone' | 'failed' | 'wrongClock' = 'made'
let wait: Promise<void> = Promise.resolve()
let goOn = () => {}

type Channel = { key: string; name: string; shown?: string; group: string; country?: string; theme?: string; line?: string; rank?: number; quality?: string; adult?: boolean; tvgId?: string }

const written = (record: string, fields: Record<string, string | number>, at = clock) => Object.entries(fields).map(([field, value]) => new FieldWrite(record, field, value, at))
const added = (record: string, element: string) => new SetAddition(record, element, clock, null)

const household = (sources: [string, string][]) =>
  emptyOverlay().mergedWith(
    [
      ...written(`profile/${profile}`, { name: 'Viewer', is_child: 0, created_at: 1 }),
      ...sources.flatMap(([id, name], at) => written(`source/${id}`, { name, refresh_interval_ms: 1, created_at: at })),
    ],
    [],
  )

async function publish(source: string, content: object): Promise<void> {
  const identifier = identifierOf(randomBytes(16))
  const { sealed, record } = await sealIndex(new TextEncoder().encode(JSON.stringify(content)), identifier, keyring)
  storage.set(identifier, sealed)
  overlay = overlay.mergedWith(written(`source_index/${source}`, record), [])
}

const indexOf = (groups: string[], channels: Channel[]) => ({
  version: 1,
  groups: groups.map((name, order) => ({ key: name, name, order })),
  channels: channels.map((channel, order) => ({ order, rank: 6, ...channel })),
})

const small: Channel[] = [
  { key: 'a-hd', name: 'BE: Alpha HD', shown: 'Alpha', group: 'Belgium', country: 'BE', theme: 'general', line: 'BE alpha', rank: 4, quality: 'HD' },
  { key: 'a-fhd', name: 'BE: Alpha FHD', shown: 'Alpha', group: 'Belgium', country: 'BE', theme: 'general', line: 'BE alpha', rank: 2, quality: 'FHD' },
  { key: 'b', name: 'BE: Beta Info', shown: 'Beta Info', group: 'Belgium', country: 'BE', theme: 'news' },
  { key: 'g1', name: 'FR: Gamma HD', shown: 'Gamma', group: 'France', country: 'FR', theme: 'sport', line: 'FR gamma', rank: 4, quality: 'HD', tvgId: 'g1' },
  { key: 'g2', name: 'FR: Gamma FHD', shown: 'Gamma', group: 'France', country: 'FR', theme: 'sport', line: 'FR gamma', rank: 2, quality: 'FHD', tvgId: 'g2' },
  { key: 'd', name: 'FR: Delta Junior', shown: 'Delta Junior', group: 'France', country: 'FR', theme: 'kids' },
  { key: 'e', name: 'Epsilon', group: 'World', theme: 'music' },
  { key: 'x', name: 'Never shown', group: 'World', adult: true },
]

const [countries, themes, qualities] = [
  ['BE', 'FR', 'NL', 'DE', 'ES', 'IT', 'PT', 'GB', 'IE', 'CH', 'AT', 'PL', 'SE', 'NO', 'DK', 'FI', 'GR', 'TR', 'LATAM', 'CA'],
  ['general', 'news', 'sport', 'kids', 'movies', 'music', 'documentary', 'series', 'regional'],
  ['FHD', 'HD', 'SD'],
]
/** As a large provider delivers them: 200 groups, a third of the channels being other qualities of one. */
const many = (count: number): Channel[] =>
  Array.from({ length: count }, (_, at) => {
    const [line, country] = [Math.floor(at / 3), countries[Math.floor(at / 3) % countries.length]!]
    const shown = `Fictive ${line}`
    const theme = themes[line % themes.length]!
    const quality = qualities[at % 3]!
    // One in two has its qualities, the others are alone.
    const isLine = line % 2 === 0
    return { key: `${at}`, name: `${country}: ${shown}${isLine ? '' : ` ${at % 3}`} ${quality}`, shown: isLine ? shown : `${shown} ${at % 3}`, group: `${country} ${line % 10}`, country, theme, quality, rank: 2 + (at % 3) * 2, line: isLine ? `${country} ${line}` : `${country} ${line} ${at % 3}` }
  })

const painted = () => new Promise<number>((done) => requestAnimationFrame(() => setTimeout(() => done(performance.now()))))

/** Later than all that was written before. */
const laterClock = () => clock.replace(/^\d+/, `${++changes}`.padStart(15, '0'))

const readSources = () => new SourceIndexes().refresh(overlay, keyring, { attachment: async (identifier) => storage.get(identifier) ?? null })

/** Stands for the journal: it keeps what is asked in the overlay of this page, and what was there before it for whoever takes it back. */
const act: Act = async (gesture) => {
  if ('of' in gesture) chosen.push([gesture.does, 'group' in gesture ? gesture.group.id : 'item' in gesture ? gesture.item : null, gesture.of.group.id, gesture.of.channel?.id ?? null])
  asked.push({ does: gesture.does, ...('many' in gesture && { ...gesture.many, ...('group' in gesture && { group: gesture.group?.id ?? null }) }), ...('name' in gesture && { name: gesture.name }), ...('after' in gesture && { after: gesture.after, before: gesture.before }) })
  await wait
  if (end === 'wrongClock') throw new WrongClock()
  if (end === 'failed') throw new Error('The disk is full')
  if (end === 'gone') return null
  const before = overlay
  if ('many' in gesture) {
    const its = gestureOf(gesture, overlay.gestures(profile, (await readSources()).delivered))
    if (!its) return null
    const { fields, entries } = writtenAll(its.changes, laterClock, overlay)
    overlay = overlay.mergedWith(fields, entries)
  } else overlay = overlay.mergedWith(...writesOf(gesture))
  await redraw()
  return async () => {
    asked.push({ does: 'undo' })
    if ((end as string) === 'gone') return false
    if ((end as string) === 'failed') throw new Error('The disk is full')
    overlay = before
    await redraw()
    return true
  }
}

function writesOf(gesture: Extract<Asked, { of: unknown }>): [FieldWrite[], SetAddition[]] {
  const { group, channel } = gesture.of
  const at = laterClock()
  const its = channel?.id ?? ''
  const own = `personal_group/${profile}/made`
  switch (gesture.does) {
    case 'addFavourite':
      return [[], [added(`favorites/${profile}`, its)]]
    case 'hideChannel':
      return [[], [added(`hidden/${profile}`, its)]]
    case 'hide':
      return [[], [added(`hidden/${profile}`, gesture.item)]]
    case 'newGroup':
      return [written(own, { name: gesture.name!, position: 'W' }, at), []]
    case 'rename':
      return [[new FieldWrite(channel ? `channel_meta/${channel.source}/${channel.key}` : group.id, 'name', gesture.name, at)], []]
    case 'deleteGroup':
      return [[new FieldWrite(group.id, 'name', null, at)], []]
    case 'move': {
      const all = (channel ? group.channels : []).map(({ id }) => id).filter((id) => id !== its)
      all.splice(gesture.after === null ? 0 : all.indexOf(gesture.after) + 1, 0, its)
      return [all.flatMap((id, place) => written(`order/${profile}/${group.id}`, { [id]: String.fromCharCode(66 + Math.floor(place / 24), 66 + (place % 24)) }, at)), []]
    }
    default:
      throw new Error(`${gesture.does} is not kept by this page`)
  }
}

function draw(read: Awaited<ReturnType<typeof readSources>>): void {
  render(
    <div class="app">
      <header class="top">
        <h1>{text('nav_list')}</h1>
      </header>
      <main>
        <ListScreen overlay={overlay} read={read} isMissing={isMissing} act={act} />
      </main>
    </div>,
    document.body,
  )
}

const redraw = async (): Promise<void> => draw(await readSources())

const actions = {
  async small(isEmpty = false): Promise<void> {
    overlay = household(isEmpty ? [] : [[main, 'Home'], [second, 'Cabin'], [third, 'Attic']])
    if (isEmpty) return
    await publish(main, indexOf(['Belgium', 'France', 'World'], small))
    await publish(third, { version: 2 })
    overlay = overlay.mergedWith([...written(`personal_group/${profile}/mine`, { name: 'Evening', position: 'V' }), ...written('channel_meta/main/d', { name: 'My cartoons' })], [
      added(`favorites/${profile}`, 'channel/main/b'),
      added(`favorites/${profile}`, 'channel/main/a-hd'),
    ])
  },

  /** A household that did much with its channels: 500 of them renamed, 100 favourites, 30 hidden, 20 moved. */
  async many(count: number): Promise<{ sealedBytes: number; rawBytes: number }> {
    overlay = household([[main, 'Home']])
    const content = indexOf([...new Set(many(count).map(({ group }) => group))], many(count))
    await publish(main, content)
    overlay = overlay.mergedWith(
      [
        ...Array.from({ length: 500 }, (_, at) => written(`channel_meta/main/${at * 7}`, { name: `Renamed ${at}` })).flat(),
        ...Array.from({ length: 20 }, (_, at) => written(`order/${profile}/country/BE`, { [`channel/main/${at * 60}`]: 'V' })).flat(),
      ],
      [...Array.from({ length: 100 }, (_, at) => added(`favorites/${profile}`, `channel/main/${at * 31}`)), ...Array.from({ length: 30 }, (_, at) => added(`hidden/${profile}`, `channel/main/${at * 53}`))],
    )
    return { sealedBytes: [...storage.values()].at(-1)!.length, rawBytes: JSON.stringify(content).length }
  },

  /** Others watch too, each with a list of their own. */
  people(names: string[]): void {
    overlay = overlay.mergedWith(names.flatMap((name, at) => written(`profile/${name.toLowerCase()}`, { name, is_child: 0, created_at: at + 2 })), [])
  },

  /** The profile is one of a child. */
  child: (): void => void (overlay = overlay.mergedWith(written(`profile/${profile}`, { is_child: 1 }, laterClock()), [])),

  /** Something that the other devices wrote is not here. */
  missing: () => void (isMissing = true),

  /** What was chosen in the menus: what it does, what it is about, and the group and the channel of the menu. */
  chosen: () => chosen,

  /** What this browser keeps in clear. */
  kept: () => ({ ...localStorage }),

  /** Another device writes, later than all that was written before. */
  async change(record: string, fields: Record<string, string | number>): Promise<void> {
    overlay = overlay.mergedWith(written(record, fields, laterClock()), [])
  },

  /** Another device hides `item`. */
  hide: (item: string): void => void (overlay = overlay.mergedWith([], [added(`hidden/${profile}`, item)])),

  /** The list that is drawn is given what there is now, as a sending does. */
  redraw,

  /** What was asked of the journal, and each time something was taken back. */
  asked: () => asked,

  /** What comes of the gestures from now on. */
  end: (next: typeof end): void => void (end = next),

  /** The next gestures wait until `goOn`, or do not. */
  hold: (isToWait = true): void => void (wait = isToWait ? new Promise((done) => (goOn = done)) : Promise.resolve()),
  goOn: (): void => goOn(),

  /** From the sealed index, as the storage gives it, to the page the browser painted; how long each part of it took. */
  async show(language: Language = 'fr'): Promise<{ opened: number; painted: number; total: number; lines: number }> {
    await chooseLanguage(language)
    render(null, document.body)
    await painted()
    const start = performance.now()
    const read = await readSources()
    const opened = performance.now()
    draw(read)
    const end = await painted()
    // Few are drawn: their count is told by the height that is kept for all of them.
    const lines = ((document.querySelector<HTMLElement>('.channels')?.offsetHeight ?? 0) - document.querySelectorAll('.channels h2').length * 48) / 60
    return { opened: opened - start, painted: end - opened, total: end - start, lines }
  },
}
export type Actions = typeof actions

keyring = await start(await firstKeyring([member('1')], words('1')), words('1'))
Object.assign(window, { actions })
