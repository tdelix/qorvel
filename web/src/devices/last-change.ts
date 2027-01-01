import { latestTime } from '../clock.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { moment, text } from '../language.ts'
import type { LastNews } from '../sync/last-news.ts'

/** When something last came from `device`, by its own clock, its app doing it by itself included; null when nothing says so, or when it says that it did in a time to come. */
export function lastChange(device: Identifier, news: LastNews): string | null {
  const at = news.get(device)
  return at === undefined || at > latestTime(null) ? null : text('site_device_last_change', moment(new Date(at), new Date()))
}
