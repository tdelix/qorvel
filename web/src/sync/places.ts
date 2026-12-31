import type { Identifier } from '../crypto/identifier.ts'
import type { KeyringDevice } from '../crypto/keyring-body.ts'
import type { Confirmed } from '../devices/confirmed.ts'
import type { Refused } from '../refused-store.ts'
import type { TakenOut } from './taken-out.ts'

/** The devices of a vault as they are shown before the 24 words sign what follows, with what is proposed for each. */
export type Places = {
  /** Those that the user answers for. */
  devices: readonly KeyringDevice[]
  /** Every one that the vault names, for whoever let another one in. */
  known: readonly KeyringDevice[]
  /** This browser, which keeps its place whatever is answered; null when it is about to take one. */
  here: KeyringDevice | null
  /** The place that this browser has, or had when it is about to take another one. */
  own: Identifier | null
  /** Those that lose theirs whatever is answered: the user asked for it before. */
  gone: readonly KeyringDevice[]
  /** Those that the user wanted out before these were shown, and that somebody else took out since: they are as the ones that leave for whoever they let in. */
  outSince: ReadonlySet<Identifier>
  /** Those of `devices` that lose their place unless the user says otherwise. One that a yes was said of about something else is among them: it is for `firstAnswers` to have the user asked. */
  leaving: ReadonlySet<Identifier>
  /** Those of `leaving` that the user took out by a former try, and that were not only proposed to be. */
  said: ReadonlySet<Identifier>
  /** Those of `leaving` that nothing was said of: they keep their place once whoever let them in does. */
  along: ReadonlySet<Identifier>
  /** Those of `leaving` that were let in, even by way of others, by one that the user took out from here, and that were not answered for since. */
  guests: ReadonlySet<Identifier>
  /** Those of `devices` that had no place any more in what this browser last knew of the vault. */
  returning: ReadonlySet<Identifier>
  /** Those of `leaving` that need no other answer past what nobody reads. */
  answered: ReadonlySet<Identifier>
  /** Those that the user kept by the answer to a question about them alone, before these were shown. */
  confirmed: Confirmed
  /** Those that the storage refuses for good, or may: with their place or not, they exchange nothing until they are added again. */
  refused: Refused
  isEndUnreadable: boolean
  isUnlikeHeld: boolean
  /** This browser has been in the vault before. */
  isBack: boolean
  takenOut: TakenOut | null
}
