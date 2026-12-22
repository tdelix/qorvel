import { ascii, base64url, hex, readBase64url } from '../../src/crypto/bytes.ts'
import type { Secret } from '../../src/crypto/secret.ts'
import { enrol, fillSlot, waitForSlot, type Slot } from '../../src/sync/mailbox.ts'
import { VaultStorage } from '../../src/sync/vault-storage.ts'
import { bytes, identifier, secret } from '../crypto/assert.ts'

const open = () => new AbortController().signal
let deviceToken: Secret | undefined
const storage = (vault: string) => new VaultStorage(identifier(vault), deviceToken!)

const actions = {
  fill: (mailbox: string, slot: Exclude<Slot, 'response'>, text: string) => fillSlot(identifier(mailbox), slot, ascii(text)),
  wait: async (mailbox: string, slot: Slot) => new TextDecoder().decode(await waitForSlot(identifier(mailbox), slot, open())),
  /** Enrols, keeps the token in memory and gives it to the test, which looks for it where it must not be. */
  enrol: async (mailbox: string, token: string) => {
    deviceToken = await enrol(identifier(mailbox), secret(hex(readBase64url(token)!)), open())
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
