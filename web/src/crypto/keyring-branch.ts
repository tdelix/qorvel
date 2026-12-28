import { hex, type Bytes } from './bytes.ts'
import { sha256 } from './hash.ts'
import { recoveryIdentifier, type Identifier } from './identifier.ts'
import { haveSameKeys, SealedKeyring, type Keyring, type KeyringReader } from './keyring.ts'
import { RefusedBytes } from './refused.ts'

/** The keyrings written after one that two devices have in common, by whoever did not know of the others: what tells which of two branches stays. */
export type KeyringBranch = {
  /** The signer of the first of them. */
  author: Identifier
  /** Whether the 24 words signed any of them. */
  isByWords: boolean
  /** Whether the 24 words were changed there. */
  hasOtherWords: boolean
  /** Those that had their place in the common one and lost it there. */
  revoked: Set<Identifier>
  firstHash: Bytes
  /** Each of them, checked against the one before. The key of the last one alone is open, for the caller to close. Null when the reader has no place there. */
  keyrings: Keyring[] | null
}

/**
 * Reads the branch `chain`, each one after the other, on top of `common`. Null when there is none, when one of them does not follow, or when nobody who
 * could signed it. From the first one in which `reader` has no place on, only who signed can be told, and who is left; of those after it, only what the words
 * of `common` signed counts, for whoever can write to the storage could have made the others.
 */
export async function readBranch(common: Keyring, chain: Uint8Array[], reader: KeyringReader): Promise<KeyringBranch | null> {
  if (chain.length === 0) return null
  const active = common.body.devices.filter(({ seen }) => !seen).map(({ identifier }) => identifier)
  const signers: Identifier[] = []
  const revoked = new Set<Identifier>()
  const keyrings: Keyring[] = []
  let [held, hasOtherWords, isOut] = [common, false, false]
  let former: Pick<SealedKeyring, 'version'> & { hash: Bytes } = common
  const closeAll = () => keyrings.forEach((keyring) => keyring.close())
  try {
    for (const bytes of chain) {
      const sealed = new SealedKeyring(bytes)
      if (sealed.vault !== common.vault || sealed.version !== former.version + 1 || hex(sealed.previousHash) !== hex(former.hash)) throw new RefusedBytes('chain')
      const opened = isOut ? null : await openUnlessOut(held, sealed, reader)
      if (opened) {
        keyrings.push(opened)
        // The key of the common one is its caller's.
        if (held !== common) held.close()
        held = opened
        signers.push(opened.body.signer)
        hasOtherWords ||= !haveSameKeys(opened.body.recovery, common.body.recovery)
        for (const { identifier, seen } of opened.body.devices) if (seen && active.includes(identifier)) revoked.add(identifier)
      } else if (!isOut || sealed.isSignedBy(common.body.recovery.signingKey)) {
        signers.push(isOut ? recoveryIdentifier : signerIn(sealed, held))
        hasOtherWords ||= sealed.isSignedTwice
        for (const identifier of active) if (!sealed.recipients.includes(identifier)) revoked.add(identifier)
        isOut = true
      }
      former = { version: sealed.version, hash: sha256(bytes) }
    }
  } catch (error) {
    closeAll()
    if (error instanceof RefusedBytes) return null
    throw error
  }
  if (isOut) closeAll()
  return { author: signers[0]!, isByWords: signers.includes(recoveryIdentifier), hasOtherWords, revoked, firstHash: sha256(chain[0]!), keyrings: isOut ? null : keyrings }
}

/** Null when all that can be checked holds, but `reader` has no place in it. */
async function openUnlessOut(held: Keyring, sealed: SealedKeyring, reader: KeyringReader): Promise<Keyring | null> {
  try {
    const opened = await held.openNext(sealed.bytes, reader)
    if (!opened) throw new RefusedBytes('fork')
    return opened
  } catch (error) {
    // One sealed to others than those it lists is refused under the same name: the reader may have its place in that one.
    if (error instanceof RefusedBytes && error.check === 'recipients' && !sealed.recipients.includes(reader.identifier)) return null
    throw error
  }
}

function signerIn(sealed: SealedKeyring, previous: Keyring): Identifier {
  const signer = sealed.signerIn(previous)
  if (!signer) throw new RefusedBytes('signature')
  return signer
}

/** Which of two branches stays. Where it is `wordsNeeded`, only the 24 words can tell: whoever stole a device, or the words of before, signs as well as the user. */
export type ForkEnd = 'ours' | 'theirs' | 'wordsNeeded'

/** The rules of the format (§ 10), in their order. */
export function endOfFork(ours: KeyringBranch, theirs: KeyringBranch): ForkEnd {
  if (ours.hasOtherWords || theirs.hasOtherWords) return 'wordsNeeded'
  if (ours.isByWords !== theirs.isByWords) return ours.isByWords ? 'ours' : 'theirs'
  if (!ours.isByWords) {
    const [isOursOut, isTheirsOut] = [theirs.revoked.has(ours.author), ours.revoked.has(theirs.author)]
    if (isOursOut && isTheirsOut) return 'wordsNeeded'
    if (isOursOut || isTheirsOut) return isOursOut ? 'theirs' : 'ours'
  }
  // In lowercase hexadecimal, the order of the bytes.
  return hex(theirs.firstHash) < hex(ours.firstHash) ? 'theirs' : 'ours'
}
