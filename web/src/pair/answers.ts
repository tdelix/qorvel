import type { Identifier } from '../crypto/identifier.ts'
import { confirming, devicesKept, isConfirmed, without as confirmedWithout, type Confirmed, type Doubt } from '../devices/confirmed.ts'
import { letInBy } from '../devices/members.ts'
import type { Places } from '../sync/places.ts'

/** What was said of the devices of a vault. */
export type Answers = {
  /** Those that lose their place, proposed or said. */
  without: ReadonlySet<Identifier>
  /** Those of `without` that nothing was said of: whoever let them in, even by way of others, loses its own. */
  along: ReadonlySet<Identifier>
  /** Those that keep their place by the answer to a question about them alone, whoever loses its own. */
  confirmed: Confirmed
  /** Those of `without` that wait for an answer still. */
  unanswered: ReadonlySet<Identifier>
  /** Those of `without` that are only proposed to be, for what is known of them: the user said nothing of these either. */
  proposed: ReadonlySet<Identifier>
}

/**
 * What is said of the devices as they are first shown. One that was kept by a yes stays where it is, whatever is doubted of it since: `toAskOf` has it asked about before anything goes on. Past what
 * nobody reads, nothing that was said keeps one.
 */
export function firstAnswers(places: Pick<Places, 'leaving' | 'said' | 'along' | 'answered' | 'confirmed' | 'isEndUnreadable'>): Answers {
  const { leaving, said, answered, isEndUnreadable } = places
  const kept = isEndUnreadable ? new Set<string>() : devicesKept(places.confirmed)
  const without = new Set([...leaving].filter((name) => said.has(name) || !kept.has(name)))
  const along = new Set([...places.along].filter((name) => without.has(name)))
  const unanswered = new Set([...without].filter((name) => isEndUnreadable && !answered.has(name)))
  const proposed = new Set([...without].filter((name) => !isEndUnreadable && !said.has(name) && !along.has(name)))
  return { without, along, confirmed: confirmedWithout(places.confirmed, without), unanswered, proposed }
}

type Shown = Pick<Places, 'known' | 'own'>

/** Those that were let in, even by way of others, by one that loses its place or lost it since the user said so, whether they keep theirs or not. */
export const takenAlong = (shown: Shown & Pick<Places, 'outSince'>, { without, along, unanswered }: Pick<Answers, 'without' | 'along' | 'unanswered'>): Set<Identifier> =>
  owedTo(shown, [...shown.outSince, ...[...without].filter((name) => !along.has(name) && !unanswered.has(name))])

export type Doubtful = Shown & Pick<Places, 'outSince' | 'devices' | 'returning' | 'guests' | 'takenOut'>

/** What there is to ask about `device`, by what is said of the others. */
export function doubtsOf(shown: Doubtful, answers: Answers, device: Identifier): Doubt[] {
  const { returning, guests, takenOut } = shown
  const [isSuspect, isRemover] = [!!takenOut?.suspects.has(device), takenOut?.by.identifier === device]
  const doubts: Record<Doubt, boolean> = {
    returning: returning.has(device),
    guest: guests.has(device) || takenAlong(shown, answers).has(device),
    remover: isSuspect && isRemover,
    suspect: isSuspect && !isRemover,
    letIn: !!takenOut?.letInBy.includes(device),
  }
  return (Object.keys(doubts) as Doubt[]).filter((doubt) => doubts[doubt])
}

/** Whether `device` came by one that the user took out, and not only by one that is proposed to be. */
export function isByChoice(shown: Doubtful, { without, along, unanswered, proposed }: Answers, device: Identifier): boolean {
  const { outSince, guests } = shown
  const chosen = [...without].filter((name) => !along.has(name) && !unanswered.has(name) && !proposed.has(name))
  return guests.has(device) || owedTo(shown, [...outSince, ...chosen]).has(device)
}

/**
 * Those that keep their place and are to be asked about before anything goes on, in that order: each that let in the one by which this browser was taken out, then those that a yes was said of
 * and that are in a doubt that it was not about.
 */
export function toAskOf(shown: Doubtful, answers: Answers): Identifier[] {
  const { without, confirmed } = answers
  const kept = devicesKept(confirmed)
  const isNew = (name: Identifier) => doubtsOf(shown, answers, name).some((doubt) => !isConfirmed(confirmed, name, doubt))
  const names = shown.devices.map(({ identifier }) => identifier).filter((name) => !without.has(name))
  const first = (shown.takenOut?.letInBy ?? []).filter((name) => names.includes(name) && !isConfirmed(confirmed, name, 'letIn'))
  return [...first, ...names.filter((name) => !first.includes(name) && kept.has(name) && isNew(name))]
}

/** Those that keep a place that they owe to one of `devices`, but for this browser and those that it let in itself. */
export function owedTo({ known, own }: Shown, devices: Iterable<Identifier>): Set<Identifier> {
  const members = known.map(({ identifier, addedBy, seen }) => ({ identifier, addedBy, isOut: seen !== null }))
  return new Set([...devices].flatMap((name) => letInBy(name, { here: own, members }, own).map(({ identifier }) => identifier)))
}

/** `before` once the user said whether `device` keeps its place, with the `doubts` that it was asked about for when it was. */
export function answered(shown: Shown & Pick<Places, 'outSince'>, before: Answers, device: Identifier, isKept: boolean, doubts: readonly Doubt[] = []): Answers {
  const [unanswered, proposed] = [less(before.unanswered, device), less(before.proposed, device)]
  const confirmed = confirming(before.confirmed, device, isKept ? doubts : [])
  const without = isKept ? less(before.without, device) : new Set([...before.without, device])
  const along = less(before.along, device)
  if (isKept) {
    const theirs = takenAlong(shown, { without, along, unanswered })
    // Those that went with it alone keep their place again.
    for (const name of along) if (!theirs.has(name)) along.delete(name), without.delete(name)
  } else {
    const kept = devicesKept(confirmed)
    // One that a yes was said of is asked about again, when it was not about that: see `toAskOf`.
    for (const name of owedTo(shown, [device])) if (!without.has(name) && !kept.has(name)) along.add(name), without.add(name)
  }
  return { without, along, confirmed, unanswered, proposed }
}

const less = (all: ReadonlySet<Identifier>, one: Identifier) => new Set([...all].filter((name) => name !== one))
