import { base64url, hex, readBase64url, type Bytes } from '../crypto/bytes.ts'
import { parseIdentifier, type Identifier } from '../crypto/identifier.ts'
import type { Keyring } from '../crypto/keyring.ts'
import type { Secret } from '../crypto/secret.ts'
import { signedEpoch } from '../crypto/signed.ts'
import type { SealedSnapshot } from '../crypto/snapshot.ts'
import { listen } from './changes.ts'
import { ask, jsonIn, StorageRefusal, type Asked } from './storage.ts'

/** 50 MiB on a slow line; a page of the journal is up to 8 MiB, a quarter more as it is sent. One that never has the time to come is asked for again without end. */
const largeTimeoutMillis = 600_000

/** 20 of the longest ones hold in an answer, and in the memory of a small device. */
export const entriesAtOnce = 20

/** What the journal is read and written under. */
export type HeldKeyring = Pick<Keyring, 'bytes' | 'epoch'>

/** The keyring in force under its number, and the last version that the 24 words signed as the storage has it: null when it does not know. */
export type KeyringInForce = { bytes: Bytes; version: number; wordsVersion: number | null }

/** Entries of the journal, in the order the storage received them. */
export type JournalPage = {
  entries: Bytes[]
  /** Where to go on from: to be kept once the entries are, even when there is none. */
  cursor: string
  hasMore: boolean
  /** The latest snapshot of the state of the vault, and the cursor up to which it stands for the journal. */
  snapshot: StoredSnapshot | null
}

export type StoredSnapshot = { attachment: Identifier; header: Bytes; covers: string }

/**
 * What the storage holds of one vault, for a device that has its token. It gives bytes that prove nothing: `Keyring`, `openEntry` and
 * `openAttachment` check them.
 */
export class VaultStorage {
  readonly vault: Identifier
  readonly #path: string
  readonly #token: Secret
  #skewMillis: number | null = null

  constructor(vault: Identifier, deviceToken: Secret) {
    this.vault = vault
    this.#path = `/vaults/${vault}`
    this.#token = deviceToken
  }

  /** How far the clock of the storage is ahead of the one of this device, by its last answer, a refusal included; null before any. */
  get skewMillis(): number | null {
    return this.#skewMillis
  }

  /** The keyring in force. */
  keyring(): Promise<Bytes> {
    return this.#ask({ method: 'GET', path: '/keyring', expected: [200] })
  }

  /** As `keyring`, with what the storage says of it. */
  async keyringInForce(): Promise<KeyringInForce> {
    const { status, bytes, headers } = await this.#asked({ method: 'GET', path: '/keyring', expected: [200] })
    const version = numberIn(headers.get('ETag')?.replace(/^(?:W\/)?"(.*)"$/, '$1'))
    if (version === null) throw new StorageRefusal(status)
    return { bytes, version, wordsVersion: numberIn(headers.get('X-QorveL-Words-Version')) }
  }

  /** One version of the keyring, to follow them one by one; null when the storage has none of that number. */
  keyringVersion(version: number): Promise<Bytes | null> {
    return unless(404, 'not_found', null, this.#ask({ method: 'GET', path: `/keyring/${version}`, expected: [200] }))
  }

  /**
   * Puts `next` in force if the one in force is still `version`. False when another came first: read it, and make the change again, unless
   * it is `next` itself, sent before by an ask whose answer was lost.
   *
   * `inForce` is the hash of the keyring seen there: one that was set aside gives its number back, and any other one is not replaced. The words, which may follow an older version than
   * that one, say by it what they set aside.
   */
  swapKeyring(version: number, next: Uint8Array, inForce: Uint8Array | null = null): Promise<boolean> {
    return unless(412, 'keyring_changed', false, this.#ask({ method: 'PUT', path: '/keyring', expected: [204], ifMatch: version, ...(inForce && { keyringHash: inForce }), body: next }).then(() => true))
  }

  /**
   * The entries after `cursor`, or from the first one there is. Null when something in the page is of a later vault key than that of `held`: nothing of
   * it is given then, not even where it ends, since to go on would be to miss it, and to write under a key that was given up. The keyring has to be
   * followed first, whatever the storage says of it. When `held` turns out to be the last one there is, nobody signed the epoch that was said: with
   * `isKeyringLast` the page is given as it is, for what has no key to wait. An entry of an author that `held` does not know asks for the
   * keyring too, before its cursor is kept. `cursor_invalid` ends the ask when the storage does not know `cursor`.
   */
  async readSince(held: HeldKeyring, cursor: string | null, { limit = entriesAtOnce, isKeyringLast = false } = {}): Promise<JournalPage | null> {
    const after = cursor === null ? '' : `&after=${encodeURIComponent(cursor)}`
    const page = readPage(jsonIn(await this.#ask({ method: 'GET', path: `/entries?limit=${limit}${after}`, expected: [200], timeoutMillis: largeTimeoutMillis })))
    if (!page) throw new StorageRefusal(200)
    const signed = page.snapshot ? [...page.entries, page.snapshot.header] : page.entries
    return !isKeyringLast && signed.some((bytes) => isAfter(bytes, held.epoch)) ? null : page
  }

  /**
   * Adds `entries`, 100 at most, all or none. False, with nothing stored, when `held` is not the keyring in force any more, or when the vault key
   * changed on the way: whoever lost its place since knows the key of these. `sendEntries` does what is to be done then.
   *
   * `isAgain` is for an ask whose answer was lost: the same bytes are not added twice, and the storage takes them for what they are even when the key
   * changed since. They are sent as they were, whatever their epoch and whatever keyring is in force, for the storage to tell.
   *
   * `files` are the attachments that `entries` name: the storage keeps them for good from then on. `blob_missing` ends the ask, with nothing stored, when it has not all of them.
   */
  async append(held: HeldKeyring, entries: Bytes[], { isAgain = false, files = [] }: { isAgain?: boolean; files?: Identifier[] } = {}): Promise<boolean> {
    if (entries.map(signedEpoch).some((epoch) => (isAgain ? epoch > held.epoch : epoch !== held.epoch))) {
      throw new RangeError('an entry is sent under the vault key in force, and no other')
    }
    if (!isAgain && hex(await this.keyring()) !== hex(held.bytes)) return false
    const asking = this.#ask({ method: 'POST', path: '/entries', expected: [200], body: { entries: entries.map(base64url), ...(files.length > 0 && { blobs: files }) }, timeoutMillis: largeTimeoutMillis })
    // Later, when another branch of the keyring took the place of the one held: to be followed as well.
    return unless(409, 'epoch_newer', false, unless(409, 'epoch_older', false, asking.then(() => true)))
  }

  /** The snapshots that are kept, the newest first, for whoever cannot read the latest one: the storage does not know which can be read. None from one that is too old to give them. `isWhole` when no entry was ever deleted, null when it does not say. */
  async snapshots(): Promise<{ all: StoredSnapshot[]; isWhole: boolean | null }> {
    const asking = this.#ask({ method: 'GET', path: '/snapshots', expected: [200] })
    const answer = await asking.catch((error: unknown) => {
      if (error instanceof StorageRefusal && (error.status === 404 || error.status === 405)) return null
      throw error
    })
    if (!answer) return { all: [], isWhole: null }
    const { snapshots, whole } = jsonIn(answer)
    const read = Array.isArray(snapshots) ? snapshots.map(readSnapshot) : [undefined]
    if (!read.every((one) => one) || typeof whole !== 'boolean') throw new StorageRefusal(200)
    return { all: read as StoredSnapshot[], isWhole: whole }
  }

  /** The sealed bytes of an attachment, null when the storage has none of that name. */
  attachment(identifier: Identifier): Promise<Bytes | null> {
    return unless(404, 'not_found', null, this.#ask({ method: 'GET', path: `/blobs/${identifier}`, expected: [200], timeoutMillis: largeTimeoutMillis }))
  }

  /**
   * Stores an attachment that an entry is about to name, in the `files` of `append`: the storage deletes one that no entry named for 30 days. Nothing replaces it. The
   * same bytes again are taken, after a lost answer.
   */
  async putAttachment(identifier: Identifier, sealed: Uint8Array): Promise<void> {
    await this.#ask({ method: 'PUT', path: `/blobs/${identifier}?for=entry`, expected: [201], body: sealed, timeoutMillis: largeTimeoutMillis })
  }

  /**
   * Publishes a snapshot that stands for the journal up to `covers`: its attachment first, which the storage has room for even when it is full, and deletes within the hour if no
   * snapshot names it. False when the storage has one that goes further. The storage does not know what is in it: from then on, others start from it.
   */
  async publishSnapshot({ identifier, sealed, header }: SealedSnapshot, covers: string): Promise<boolean> {
    await this.#ask({ method: 'PUT', path: `/blobs/${identifier}?for=snapshot`, expected: [201], body: sealed, timeoutMillis: largeTimeoutMillis })
    const body = { blob: identifier, header: base64url(header), covers }
    return unless(409, 'snapshot_older', false, this.#ask({ method: 'POST', path: '/snapshots', expected: [204], body }).then(() => true))
  }

  /** Deletes an attachment that nothing names, or no more. One that is not there is no matter. */
  async dropAttachment(identifier: Identifier): Promise<void> {
    await this.#ask({ method: 'DELETE', path: `/blobs/${identifier}`, expected: [204] })
  }

  /** Has the storage refuse `device` from now on, for good. Nothing is said of one that it does not know. It leaves though the page goes. */
  async dropDevice(device: Identifier): Promise<void> {
    await this.#ask({ method: 'DELETE', path: `/devices/${device}`, expected: [204], isKeptAlive: true })
  }

  /** As `listen`, to the changes of this vault. */
  listen(onChange: () => void, signal: AbortSignal): Promise<never> {
    return listen(`${this.#path}/changes`, this.#token, onChange, signal)
  }

  async #ask(asked: Asked): Promise<Bytes> {
    return (await this.#asked(asked)).bytes
  }

  #asked({ path, ...asked }: Asked): ReturnType<typeof ask> {
    const onDate = (date: number) => void (this.#skewMillis = date - Date.now())
    return ask({ ...asked, path: this.#path + path, token: this.#token, onDate })
  }
}

const numberIn = (written: string | null | undefined): number | null => (written && /^\d{1,10}$/.test(written) ? Number(written) : null)

/** What `asking` gives, or `instead` when it is refused for that reason. */
async function unless<Answer, Instead>(status: number, code: string, instead: Instead, asking: Promise<Answer>): Promise<Answer | Instead> {
  try {
    return await asking
  } catch (error) {
    if (error instanceof StorageRefusal && error.is(status, code)) return instead
    throw error
  }
}

function readPage({ entries, cursor, more, snapshot }: Record<string, unknown>): JournalPage | null {
  if (!Array.isArray(entries) || typeof cursor !== 'string' || typeof more !== 'boolean') return null
  const read = entries.map(asBytes).filter((entry) => entry !== null)
  const latest = readSnapshot(snapshot)
  return read.length === entries.length && latest !== undefined ? { entries: read, cursor, hasMore: more, snapshot: latest } : null
}

/** Undefined for what is neither a snapshot nor none. */
function readSnapshot(given: unknown): StoredSnapshot | null | undefined {
  if (given === null) return null
  const { blob, header, covers } = (given ?? {}) as Record<string, unknown>
  const [attachment, sealed] = [parseIdentifier(blob), asBytes(header)]
  return attachment && sealed && typeof covers === 'string' ? { attachment, header: sealed, covers } : undefined
}

const asBytes = (written: unknown): Bytes | null => (typeof written === 'string' ? readBase64url(written) : null)

/** Whoever reads an entry of no known form leaves it out: it says nothing of the keyring. */
function isAfter(sealed: Bytes, epoch: number): boolean {
  try {
    return signedEpoch(sealed) > epoch
  } catch {
    return false
  }
}
