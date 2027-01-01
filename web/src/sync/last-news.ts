import { nameInClocks } from '../clock.ts'
import type { Identifier } from '../crypto/identifier.ts'
import type { ReadEntry } from './entry-reader.ts'
import { readClock, type Overlay } from '../shared/shared.mjs'
import { readRecords } from './records.ts'

/** When each device last changed something, by its own clock. An entry has no date but those of what it says. */
export type LastNews = ReadonlyMap<Identifier, number>

/** `news` once `entries` are read. What an entry repeats of another device says nothing of its author. */
export function laterNews(news: LastNews, entries: Pick<ReadEntry, 'author' | 'records'>[]): LastNews {
  const later = new Map(news)
  for (const { author, records } of entries) {
    const { fields, entries: additions } = readRecords(records)
    const clocks = [...fields.map(({ clock }) => clock), ...additions.map(({ tag }) => tag)].map((text) => readClock(text)!)
    const own = clocks.filter(({ device }) => device === nameInClocks(author)).map(({ time }) => time)
    for (const time of [...own, ...additions.map(({ removedAt }) => removedAt ?? 0)]) note(later, author, time)
  }
  return later
}

/** The latest that `state` still has of each device: all that is known of those whose entries a snapshot stands for. */
export function lastClockOf({ writes, additions }: Overlay): LastNews {
  const news = new Map<Identifier, number>()
  for (const text of [...writes.map(({ clock }) => clock), ...additions.map(({ tag }) => tag)]) {
    const { device, time } = readClock(text)!
    note(news, device.replaceAll('-', '') as Identifier, time)
  }
  return news
}

/** When each device last changed something, by all that is known here: `read` is what the entries said, null when some of them cannot be read yet, and then nothing is told. */
export function newsOf(read: LastNews | null, state: Overlay): LastNews {
  const news = new Map(read)
  if (read) for (const [device, time] of lastClockOf(state)) note(news, device, time)
  return news
}

function note(news: Map<Identifier, number>, device: Identifier, time: number): void {
  if (time > (news.get(device) ?? 0)) news.set(device, time)
}
