export type Check =
  /** The first byte names a format this code does not know. */
  | 'version'
  /** Shorter, longer or cut elsewhere than the format allows. */
  | 'length'
  /** An X25519 key of low order: the shared secret would be zero, known to everyone. */
  | 'publicKey'
  /** Changed, sealed under another key, or moved from where it was sealed for. */
  | 'decryption'
  /** Padded in another way than the one there is for its length. */
  | 'padding'
  /** More than the largest tier of padding holds, or than a device can read once decompressed. */
  | 'tooLarge'
  /** Decrypted, but not what should be inside. */
  | 'content'
  /** Written by a device that the keyring does not know, or that has no right to write it. */
  | 'author'
  /** Not signed by its author, or signed for another place. */
  | 'signature'
  /** Other bytes than those the signed reference names, though they decrypt. */
  | 'hash'
  /** A keyring or a backup of another vault. */
  | 'vault'
  /** A keyring older than the one held: the storage, or whoever writes to it, goes back in time. */
  | 'rollback'
  /** Another keyring of the version held: two branches, of which only their signers or the user can tell the right one. */
  | 'fork'
  /** A keyring of a later version: those in between have to be read first. */
  | 'gap'
  /** A keyring that does not follow the one held. */
  | 'chain'
  /** A keyring whose epoch goes back, jumps, or stays when it had to rise, or that is not the one of its backup. */
  | 'epoch'
  /** A keyring that is not sealed to this reader, who may have been revoked, or sealed to others than those it lists. */
  | 'recipients'
  /** A keyring in which a revoked device is active again. */
  | 'returned'
  /** A new device that is not the one whose hash came first. */
  | 'commitment'
  /** A new device with the identifier or a key of one that the keyring already has. */
  | 'known'

/** Sealed bytes a reader does not take, or data a writer cannot seal. It names the check alone: no key, no decrypted value. */
export class RefusedBytes extends Error {
  override readonly name = 'RefusedBytes'
  readonly check: Check

  constructor(check: Check) {
    super(`refused: ${check}`)
    this.check = check
  }
}
