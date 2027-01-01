import { SetAddition, type Overlay } from '../shared/shared.mjs'

/** What the deletion of a source, or of a profile, takes away from the household, by what the user calls it. */
export type Going = { favourites: number; groups: number; playlists: number; hidden: number; corrections: number; places: number; resumes: number; seen: number; reminders: number }

/**
 * What goes with what is `deleted` at the time `now`: what the merge itself drops of `overlay` once it is told of the deletion, so that nothing is counted that stays. What was cleared or taken
 * out before counts for nothing.
 */
export function goingWith(overlay: Overlay, deleted: { source: string } | { profile: string }, now: number): Going {
  const [record, id] = 'source' in deleted ? ['deleted_sources', deleted.source] : ['deleted_profiles', deleted.profile]
  const after = overlay.mergedWith([], [new SetAddition(record, encoded(id), earliest, null)])
  const going: Going = { favourites: 0, groups: 0, playlists: 0, hidden: 0, corrections: 0, places: 0, resumes: 0, seen: 0, reminders: 0 }

  const stays = new Set(after.additions.map(({ record, element, tag }) => JSON.stringify([record, element, tag])))
  const gone = new Set(overlay.additions.filter(({ record, element, tag, removedAt }) => (removedAt ?? null) === null && !stays.has(JSON.stringify([record, element, tag]))).map(({ record, element }) => JSON.stringify([record, element])))
  const named = new Set(overlay.writes.filter(({ field, value }) => field === 'name' && (value ?? null) !== null).map(({ record }) => record))
  for (const one of gone) {
    const [record] = JSON.parse(one) as [string, string]
    const type = record.split('/')[0]!
    if (type === 'favorites' || type === 'title_favorites') going.favourites++
    else if (type === 'hidden' || type === 'hidden_categories') going.hidden++
    // One without a name was deleted.
    else if (type === 'personal_group' && named.has(record)) going.groups++
    else if ((type === 'playlist' || type === 'title_playlist') && named.has(record)) going.playlists++
  }

  const staying = new Set(after.writes.map(({ record, field }) => JSON.stringify([record, field])))
  const corrected = new Set<string>()
  const reminders = new Map<string, Map<string, unknown>>()
  const erased = new Map(overlay.writes.filter(({ record, field, value }) => record.startsWith('history_erasure/') && field === 'erased' && (value ?? null) !== null).map(({ record, clock }) => [record.split('/')[1]!, clock]))
  for (const { record, field, value, clock } of overlay.writes) {
    if ((value ?? null) === null || staying.has(JSON.stringify([record, field]))) continue
    const [type, profile] = record.split('/') as [string, string | undefined]
    if (type === 'order') going.places++
    else if ((type === 'channel_meta' || type === 'group_meta') && !/^(delivered_|apart\/)/.test(field)) corrected.add(record)
    else if (type === 'resume' && field === 'position_ms') going.resumes++
    else if (type === 'history' && field === 'watched_at' && clock > (erased.get(profile!) ?? '')) going.seen++
    else if ((type === 'episodes_seen' && field.startsWith('episode/')) || (type === 'movies_seen' && field.startsWith('movie/'))) going.seen++
    else if (type === 'reminder') reminders.set(record, (reminders.get(record) ?? new Map()).set(field, value))
  }
  going.corrections = corrected.size
  // One that is over is told by nobody.
  for (const said of reminders.values()) if (said.has('start') && Number(said.get('stop') ?? said.get('start')) > now) going.reminders++
  return going
}

/** Every clock value comes after it. */
const earliest = '000000000000000:0000000000:'

/** As the element of a set names one. */
export const encoded = (id: string): string => id.replace(/%/g, '%25').replace(/\//g, '%2F')
