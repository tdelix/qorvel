import { render } from 'preact'
import { randomBytes, type Bytes } from '../../src/crypto/bytes.ts'
import { identifierOf, type Identifier } from '../../src/crypto/identifier.ts'
import type { Keyring } from '../../src/crypto/keyring.ts'
import { chooseLanguage, text, type Language } from '../../src/language.ts'
import { ListScreen } from '../../src/list/list-screen.tsx'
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

  /** Something that the other devices wrote is not here. */
  missing: () => void (isMissing = true),

  /** What this browser keeps in clear. */
  kept: () => ({ ...localStorage }),

  /** Later than all that was written before. */
  async change(record: string, fields: Record<string, string | number>): Promise<void> {
    overlay = overlay.mergedWith(written(record, fields, clock.replace('1', `${++changes}`)), [])
  },

  /** From the sealed index, as the storage gives it, to the page the browser painted; how long each part of it took. */
  async show(language: Language = 'fr'): Promise<{ opened: number; painted: number; total: number; lines: number }> {
    await chooseLanguage(language)
    render(null, document.body)
    await painted()
    const start = performance.now()
    const read = await new SourceIndexes().refresh(overlay, keyring, { attachment: async (identifier) => storage.get(identifier) ?? null })
    const opened = performance.now()
    render(
      <div class="app">
        <header class="top">
          <h1>{text('nav_list')}</h1>
        </header>
        <main>
          <ListScreen overlay={overlay} read={read} isMissing={isMissing} />
        </main>
      </div>,
      document.body,
    )
    const end = await painted()
    // Few are drawn: their count is told by the height that is kept for all of them.
    const lines = ((document.querySelector<HTMLElement>('.channels')?.offsetHeight ?? 0) - document.querySelectorAll('.channels h2').length * 44) / 60
    return { opened: opened - start, painted: end - opened, total: end - start, lines }
  },
}
export type Actions = typeof actions

keyring = await start(await firstKeyring([member('1')], words('1')), words('1'))
Object.assign(window, { actions })
