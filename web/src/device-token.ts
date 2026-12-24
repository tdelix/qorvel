import { ascii, concat, randomBytes, type Bytes } from './crypto/bytes.ts'
import { identifierBytes, type Identifier } from './crypto/identifier.ts'
import { Secret } from './crypto/secret.ts'
import { done, type Stores } from './database.ts'

const tokenName = 'token'
const nonceBytes = 12

/** The device that the storage gave a token to, and the vault that it is good for. */
export type TokenOwner = { device: Identifier; vault: Identifier }
/** `key` is used by the browser and given to nobody, this site included: `sealed` alone, or read off the disk, is no token. */
type SealedToken = { key: CryptoKey; sealed: Bytes }

const boundTo = ({ device, vault }: TokenOwner): Bytes => concat(ascii('qorvel/v1/site-token'), identifierBytes(vault), identifierBytes(device))

/** To be done before the transaction that keeps it, which does not wait for the encryption. The caller closes `token`. */
export async function sealToken(token: Secret, owner: TokenOwner): Promise<SealedToken> {
  const key = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt'])
  const nonce = randomBytes(nonceBytes)
  const sealed = await token.read((bytes) => crypto.subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: boundTo(owner) }, key, bytes))
  return { key, sealed: concat(nonce, new Uint8Array(sealed)) }
}

/** To be called in the transaction that keeps the vault: the storage gives a token once, and a vault without it exchanges with nobody. */
export const keepToken = async (store: Stores, token: SealedToken): Promise<void> => void (await done(store('device').put(token, tokenName)))

export const readToken = async (store: Stores): Promise<SealedToken | null> => (await done<SealedToken | undefined>(store('device').get(tokenName))) ?? null

/** The caller closes what comes out. Fails for the token of another device or of another vault. */
export async function openToken({ key, sealed }: SealedToken, owner: TokenOwner): Promise<Secret> {
  const opened = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: sealed.slice(0, nonceBytes), additionalData: boundTo(owner) }, key, sealed.slice(nonceBytes))
  return new Secret(new Uint8Array(opened))
}
