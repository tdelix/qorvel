import { ascii, base64url, hex, readBase64url } from '../../src/crypto/bytes.ts'
import type { Secret } from '../../src/crypto/secret.ts'
import { Mailbox, type Slot } from '../../src/sync/mailbox.ts'
import { VaultStorage } from '../../src/sync/vault-storage.ts'
import { bytes, identifier, secret } from '../crypto/assert.ts'

const open = (mailbox: string) => new Mailbox(identifier(mailbox), new AbortController().signal)
let deviceToken: Secret | undefined
const storage = (vault: string) => new VaultStorage(identifier(vault), deviceToken!)

const actions = {
  fill: (mailbox: string, slot: Exclude<Slot, 'response'>, text: string) => open(mailbox).fill(slot, ascii(text)),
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
  swap: (vault: string, version: number, next: string) => storage(vault).swapKeyring(version, bytes(next)),
}
export type Actions = typeof actions

Object.assign(window, { actions })
