import type { Identifier } from '../crypto/identifier.ts'

/**
 * Why a device keeps its place only by a yes. `returning`: it was taken out already. `guest`: one that is taken out let it in, even by way of others. `remover`: it took this browser out.
 * `suspect`: it came by the one that did, even by way of others. `letIn`: it let that one in.
 */
export type Doubt = 'returning' | 'guest' | 'remover' | 'suspect' | 'letIn'

/**
 * The devices that the user kept by the answer to a question about them alone, each with every doubt that there was of it then: a yes says nothing of one that came since. It is kept on the disk as it is.
 * What was kept there before it told the doubts has the identifiers alone, and confirms nothing.
 */
export type Confirmed = ReadonlySet<`${string} ${Doubt}`>

const yes = (device: Identifier, doubt: Doubt) => `${device} ${doubt}` as const

export const isConfirmed = (confirmed: Confirmed, device: Identifier, doubt: Doubt): boolean => confirmed.has(yes(device, doubt))

/** `confirmed` once the user said yes of `device`, of which there are `doubts`: they take the place of those of before. With none, nothing is confirmed of it any more. */
export const confirming = (confirmed: Confirmed, device: Identifier, doubts: readonly Doubt[]): Confirmed => new Set([...without(confirmed, new Set([device])), ...doubts.map((doubt) => yes(device, doubt))])

/** Those that a yes was said of, whatever it was about. */
export const devicesKept = (confirmed: Confirmed): Set<string> => new Set([...confirmed].map((one) => one.split(' ')[0]!))

/** `confirmed`, but for what is of one of `devices`. */
export const without = (confirmed: Confirmed, devices: ReadonlySet<string>): Confirmed => new Set([...confirmed].filter((one) => !devices.has(one.split(' ')[0]!)))

/** `confirmed`, but for what was said of guests: it was about those that were out then, and says nothing of another one that leaves. */
export const withoutGuests = (confirmed: Confirmed): Confirmed => new Set([...confirmed].filter((one) => !one.endsWith(' guest')))

/** Those that the user keeps though whoever let them in is out. */
export const guestsKept = (confirmed: Confirmed): Identifier[] => [...confirmed].flatMap((one) => (one.endsWith(' guest') ? [one.split(' ')[0] as Identifier] : []))

/** Whether what the disk has is a set of names, of whatever is told of devices: what is not is to stop nothing. */
export const isOfNames = <Name extends string>(kept: ReadonlySet<Name> | undefined): kept is ReadonlySet<Name> => kept instanceof Set && [...kept].every((name) => typeof name === 'string')
