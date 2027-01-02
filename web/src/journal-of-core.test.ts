// A journal and a snapshot that the app wrote, spec/sync/journal-v1.json, read here as an exchange does. The app's own tests read the same file.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { beforeAll, expect, test } from 'vitest'
import type { Bytes } from './crypto/bytes.ts'
import { parseIdentifier, recoveryIdentifier } from './crypto/identifier.ts'
import { Keyring } from './crypto/keyring.ts'
import { readRecoveryWords } from './crypto/recovery-code.ts'
import { RecoveryKeys } from './crypto/recovery-keys.ts'
import { signedValue } from './crypto/signed-json.ts'
import { openSnapshotHeader, openSnapshotState } from './crypto/snapshot.ts'
import { recipientOf } from './crypto/x25519.ts'
import { merged } from './refused-records.ts'
import { emptyOverlay, type Overlay } from './shared/shared.mjs'
import type { HeldCounters } from './sync/counters.ts'
import { openEntries, type JournalWarning } from './sync/entry-reader.ts'
import { readRecords } from './sync/records.ts'

type Journal = { words: string; vault: string; keyrings: string[]; entries: string[]; snapshot: { covers: number; header: string; attachment: string }; state: unknown[] }

const journal = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/journal-v1.json'), 'utf8')) as Journal
const vault = parseIdentifier(journal.vault)!
const bytes = (written: string): Bytes => new Uint8Array(Buffer.from(written, 'base64'))
const entries = journal.entries.map(bytes)
let keyring: Keyring

beforeAll(async () => {
  const typed = readRecoveryWords(journal.words)
  if (typed.kind !== 'valid') throw new Error(typed.kind)
  const words = new RecoveryKeys(typed.entropy)
  const reader = { identifier: recoveryIdentifier, recipient: recipientOf(words.sealingPair().privateKey) }
  const [first, ...later] = journal.keyrings.map(bytes)
  keyring = await Keyring.openWithWords(first!, vault, words)
  for (const next of later) keyring = (await keyring.openNext(next, reader))!
})

/** `state` with `entries`, and what was warned of. */
function read(entries: Bytes[], state: Overlay, covered: HeldCounters = new Map()) {
  const warnings: JournalWarning[] = []
  const { read: opened } = openEntries(entries, { keyring, covered, isKeyringLast: false, warn: (warning) => warnings.push(warning) })!
  return { count: opened.length, warnings, state: opened.reduce((overlay, { records }) => merged(overlay, readRecords(records)), state) }
}

const textsOf = ({ writes, additions }: Overlay) =>
  [...writes.map(({ record, field, value, clock }) => [record, field, value ?? null, clock]), ...additions.map(({ record, element, tag, removedAt }) => [record, element, tag, removedAt ?? null])].map((one) => JSON.stringify(one)).sort()
/** Read as signed bytes are, for their numbers. */
const expected = () => textsOf(merged(emptyOverlay(), readRecords(signedValue(new TextEncoder().encode(JSON.stringify(journal.state))) as unknown[])))

test('the entries that the app wrote give its state, whatever their order', () => {
  expect(expected().length).toBeGreaterThan(15)
  expect(keyring.epoch).toBe(2)
  const inOrder = read(entries, emptyOverlay())
  expect(inOrder).toMatchObject({ count: entries.length, warnings: [] })
  expect(textsOf(inOrder.state)).toEqual(expected())
  expect(textsOf(read(entries.toReversed(), inOrder.state).state)).toEqual(expected())
  expect(textsOf(read(entries.toReversed(), emptyOverlay()).state)).toEqual(expected())
})

test('so do its snapshot and the entries that follow it', async () => {
  const { covers } = journal.snapshot
  const vaultKey = keyring.vaultKeyOf(2)!
  const header = openSnapshotHeader(bytes(journal.snapshot.header), vault, vaultKey, (author) => keyring.signingKeyOf(author))
  const state = merged(emptyOverlay(), readRecords(await openSnapshotState(bytes(journal.snapshot.attachment), header, vault, vaultKey)))
  expect(covers).toBeLessThan(entries.length)
  expect(textsOf(state)).not.toEqual(expected())
  expect(textsOf(read(entries.slice(covers), state, header.covered).state)).toEqual(expected())
})
