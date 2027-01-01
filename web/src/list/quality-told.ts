import { language, text } from '../language.ts'
import { without } from '../overlay-parts.ts'
import type { Overlay, ShownGroup, Source } from '../shared/shared.mjs'
import type { Ranking } from './effective-list.ts'
import type { Asked } from './item-menu.ts'
import { titleOf } from './names.ts'
import { familiesOf } from './qualities.ts'
import { asOne } from './whole.ts'

/** The list as it is once the gesture is made. */
export type Now = { overlay: Overlay; delivered: Source[]; ranking: Ranking }

/** Where a quality is: the group it shows in, null for the one that the gesture was made in, or what hides it. */
type Place = { isWithOthers: boolean } & ({ group: string | null } | { by: string })

/**
 * What came of a quality that was separated, or put back. A channel of no theme has that of its line: the quality, or those it left, may go with it to another group, which may be
 * hidden.
 */
export function toldOfQuality({ does, quality, named, of, profile }: Extract<Asked, { does: 'separate' | 'regroup' }>, { overlay, delivered, ranking }: Now): string {
  const family = familiesOf(delivered, [quality])
  const { groups } = overlay.list(profile, family)
  const every = () => without(overlay, (record) => record === `hidden/${profile}`).list(profile, family).groups
  const hiders = new Set(overlay.elementsOf(`hidden/${profile}`).map(asOne))
  /** Null for one that is hidden by itself, or is there no more: there is no saying where it is. */
  const placeOf = (id: string): Place | null => {
    if (hiders.has(id)) return null
    const shown = groups.filter(holds(id))
    const its = shown.find((group) => group.id === of.group.id) ?? shown.find(({ grouping }) => grouping === ranking)
    if (its) return { group: its.id === of.group.id ? null : titleOf(its), isWithOthers: isInLine(its, id) }
    const by = every().filter((group) => hiders.has(asOne(group.id)) && holds(id)(group))
    return by.length > 0 ? { by: new Intl.ListFormat(language.value).format(by.map(titleOf)), isWithOthers: isInLine(by[0]!, id) } : null
  }

  const its = placeOf(quality)
  if (does === 'regroup') {
    if (!its?.isWithOthers) return text('site_quality_is_back', named)
    if ('by' in its) return text('site_quality_is_back_hidden', named, its.by)
    return its.group === null ? text('site_quality_is_regrouped', named) : text('site_quality_is_regrouped_in', named, its.group)
  }
  const told = !its
    ? text('site_quality_is_apart', named)
    : 'by' in its
      ? text('site_quality_is_separated_hidden', named, its.by)
      : its.group === null
        ? text('site_quality_is_separated', named)
        : text('site_quality_is_separated_in', named, its.group)
  // They are together still: one tells it of them all.
  const others = (of.channel?.qualities ?? []).filter((id) => id !== quality).map(placeOf).find((place) => place && ('by' in place || place.group !== null))
  if (!others) return told
  return `${told} ${'by' in others ? text('site_quality_others_hidden', others.by) : text('site_quality_others_in', others.group!)}`
}

const holds = (id: string) => ({ channels }: ShownGroup): boolean => channels.some((line) => line.id === id || line.qualities.includes(id))
const isInLine = ({ channels }: ShownGroup, id: string): boolean => channels.some(({ qualities }) => qualities.length > 1 && qualities.includes(id))
