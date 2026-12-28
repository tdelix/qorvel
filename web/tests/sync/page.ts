import { ascii, base64url, hex, readBase64url } from '../../src/crypto/bytes.ts'
import { sha256 } from '../../src/crypto/hash.ts'
import type { Secret } from '../../src/crypto/secret.ts'
import { Mailbox, type Slot } from '../../src/sync/mailbox.ts'
import { VaultStorage, type JournalPage } from '../../src/sync/vault-storage.ts'
import { bytes, identifier, secret } from '../crypto/assert.ts'

const open = (mailbox: string) => new Mailbox(identifier(mailbox), new AbortController().signal)
let deviceToken: Secret | undefined
const storage = (vault: string) => new VaultStorage(identifier(vault), deviceToken!)

type Held = { bytes: string; epoch: number }
const keyringOf = (held: Held) => ({ ...held, bytes: bytes(held.bytes) })
const inHex = ({ entries, snapshot, ...page }: JournalPage) => ({ ...page, entries: entries.map(hex), snapshot: snapshot && { ...snapshot, header: hex(snapshot.header) } })
const leaving = new AbortController()
let heard = 0

const actions = {
  fill: (mailbox: string, slot: Exclude<Slot, 'response'>, text: string) => open(mailbox).fill(slot, ascii(text)),
  /** Leaves the first message, then gives the pairing up at once, or as the user leaves the screen while waiting. */
  giveUp: async (mailbox: string, isWaiting: boolean) => {
    const leaving = new AbortController()
    const box = new Mailbox(identifier(mailbox), leaving.signal)
    await box.fill('commitment', ascii('mine'))
    if (!isWaiting) return box.close()
    const waiting = box.waitFor('response').catch(() => {})
    leaving.abort()
    await waiting
  },
  wait: async (mailbox: string, slot: Slot) => new TextDecoder().decode(await open(mailbox).waitFor(slot)),
  /** Enrols, keeps the token in memory and gives it to the test, which looks for it where it must not be. */
  enrol: async (mailbox: string, token: string) => {
    deviceToken = await open(mailbox).enrol(secret(hex(readBase64url(token)!)))
    return deviceToken.read(base64url)
  },
  keyring: async (vault: string) => hex(await storage(vault).keyring()),
  keyringVersion: async (vault: string, version: number) => {
    const found = await storage(vault).keyringVersion(version)
    return found && hex(found)
  },
  /** Takes the token of a device that was let in some other way. */
  hold: (token: string) => void (deviceToken = secret(hex(readBase64url(token)!))),
  readSince: async (vault: string, held: Held, cursor: string | null, limit: number) => {
    const page = await storage(vault).readSince(keyringOf(held), cursor, { limit })
    return page && inHex(page)
  },
  /** Those that are kept, with their headers in hexadecimal. */
  snapshots: async (vault: string) => (await storage(vault).snapshots()).all.map((one) => ({ ...one, header: hex(one.header) })),
  append: (vault: string, held: Held, entries: string[]) => storage(vault).append(keyringOf(held), entries.map(bytes)),
  /** Stores bytes that nobody else knows, and gives their hash. */
  putRandomAttachment: async (vault: string, name: string, size: number) => {
    const sealed = new Uint8Array(size)
    for (let at = 0; at < size; at += 65_536) crypto.getRandomValues(sealed.subarray(at, at + 65_536))
    await storage(vault).putAttachment(identifier(name), sealed)
    return hex(sha256(sealed))
  },
  attachmentHash: async (vault: string, name: string) => {
    const sealed = await storage(vault).attachment(identifier(name))
    return sealed && hex(sha256(sealed))
  },
  listen: (vault: string) => void storage(vault).listen(() => heard++, leaving.signal).catch(() => {}),
  heard: () => heard,
  leave: () => leaving.abort(),
  swap: (vault: string, version: number, next: string) => storage(vault).swapKeyring(version, bytes(next)),
}
export type Actions = typeof actions

Object.assign(window, { actions })
