import type { Identifier } from '../crypto/identifier.ts'
import { letInBy } from '../devices/members.ts'
import type { Places } from '../sync/places.ts'

/** What was said of the devices of a vault. */
export type Answers = {
  /** Those that lose their place, proposed or said. */
  without: ReadonlySet<Identifier>
  /** Those of `without` that nothing was said of: whoever let them in, even by way of others, loses its own. */
  along: ReadonlySet<Identifier>
  /** Those that keep their place by the answer to a question about them alone, whoever loses its own. */
  confirmed: ReadonlySet<Identifier>
  /** Those of `without` that wait for an answer still. */
  unanswered: ReadonlySet<Identifier>
}

type Shown = Pick<Places, 'known' | 'own'>

/** Those that were let in, even by way of others, by one that loses its place or lost it since the user said so, whether they keep theirs or not. */
export const takenAlong = (shown: Shown & Pick<Places, 'outSince'>, { without, along, unanswered }: Pick<Answers, 'without' | 'along' | 'unanswered'>): Set<Identifier> =>
  owedTo(shown, [...shown.outSince, ...[...without].filter((name) => !along.has(name) && !unanswered.has(name))])

/** Those that keep a place that they owe to one of `devices`, but for this browser and those that it let in itself. */
export function owedTo({ known, own }: Shown, devices: Iterable<Identifier>): Set<Identifier> {
  const members = known.map(({ identifier, addedBy, seen }) => ({ identifier, addedBy, isOut: seen !== null }))
  return new Set([...devices].flatMap((name) => letInBy(name, { here: own, members }, own).map(({ identifier }) => identifier)))
}

/** `before` once the user said whether `device` keeps its place, `isConfirmed` when that was asked about it alone. */
export function answered(shown: Shown & Pick<Places, 'outSince'>, before: Answers, device: Identifier, isKept: boolean, isConfirmed: boolean): Answers {
  const unanswered = less(before.unanswered, device)
  const confirmed = isConfirmed ? new Set([...before.confirmed, device]) : less(before.confirmed, device)
  const without = isKept ? less(before.without, device) : new Set([...before.without, device])
  const along = less(before.along, device)
  if (isKept) {
    const theirs = takenAlong(shown, { without, along, unanswered })
    // Those that went with it alone keep their place again.
    for (const name of along) if (!theirs.has(name)) along.delete(name), without.delete(name)
  } else {
    for (const name of owedTo(shown, [device])) if (!without.has(name) && !confirmed.has(name)) along.add(name), without.add(name)
  }
  return { without, along, confirmed, unanswered }
}

const less = (all: ReadonlySet<Identifier>, one: Identifier) => new Set([...all].filter((name) => name !== one))
