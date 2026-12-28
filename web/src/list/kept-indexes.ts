import { ascii, concat, randomBytes, u32, type Bytes } from '../crypto/bytes.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { done, inTransaction } from '../database.ts'
import { vaultHere } from '../device-store.ts'
import { readKeptState } from '../shared-state.ts'
import { IndexPlace } from '../shared/shared.mjs'

/** An index as the storage gave it, sealed, with what the record said of it then: whoever reads it checks it again. */
export type KeptIndex = { place: IndexPlace; sealed: Bytes }

/** The indexes that a browser has without asking for them, by source. */
export type KeptIndexes = {
  read(source: string): Promise<KeptIndex | null>
  /** Nothing is kept when this browser is not of `vault` any more: whoever reads one may not know yet. */
  keep(vault: Identifier, source: string, index: KeptIndex): Promise<void>
  /** Forgets those of any other source, unless this browser is not of `vault` any more. */
  keepOnly(vault: Identifier, sources: Set<string>): Promise<void>
}

const nonceBytes = 12
const lengthBytes = 4

/**
 * On the disk, under the key that seals the state: the browser uses it and gives it to nobody, so that not even the 24 words open what is there without this browser.
 * Nothing is kept of a browser that is of no vault. It is there to do without the storage for a while: a disk that is full, or that does not answer, fails nothing.
 */
export const indexesOnDisk: KeptIndexes = {
  read: (source) =>
    orElse(null, async () => {
      const { key, kept } = await inTransaction('readonly', ['device', 'indexes'], async (store) => ({
        key: (await readKeptState(store))?.key,
        kept: await done<Bytes | undefined>(store('indexes').get(source)),
      }))
      if (!key || !kept) return null
      const content = new Uint8Array(await crypto.subtle.decrypt(cipher(kept.slice(0, nonceBytes), source), key, kept.slice(nonceBytes)))
      const end = lengthBytes + new DataView(content.buffer).getUint32(0)
      const said = JSON.parse(new TextDecoder().decode(content.subarray(lengthBytes, end))) as ConstructorParameters<typeof IndexPlace>
      return { place: new IndexPlace(...said), sealed: content.slice(end) }
    }),

  keep: (vault, source, { place, sealed }) =>
    orElse(undefined, async () => {
      const key = await inTransaction('readonly', ['device'], async (store) => ((await vaultHere(store)) === vault ? (await readKeptState(store))?.key : undefined))
      if (!key) return
      const { attachment, key: fileKey, sha256, size, rawSize, digest, madeAt } = place
      const said = new TextEncoder().encode(JSON.stringify([attachment, fileKey, sha256, size, rawSize, digest, madeAt]))
      const nonce = randomBytes(nonceBytes)
      const kept = concat(nonce, new Uint8Array(await crypto.subtle.encrypt(cipher(nonce, source), key, concat(u32(said.length), said, sealed))))
      await inTransaction('readwrite', ['device', 'indexes'], async (store) => {
        // The vault may have been left meanwhile, and nothing of it is to stay.
        if ((await vaultHere(store)) === vault) await done(store('indexes').put(kept, source))
      })
    }),

  keepOnly: (vault, sources) =>
    orElse(undefined, () =>
      inTransaction('readwrite', ['device', 'indexes'], async (store) => {
        if ((await vaultHere(store)) !== vault) return
        for (const source of await done(store('indexes').getAllKeys())) if (!sources.has(source as string)) await done(store('indexes').delete(source))
      }),
    ),
}

const cipher = (nonce: Bytes, source: string) => ({ name: 'AES-GCM', iv: nonce, additionalData: concat(ascii('index '), new TextEncoder().encode(source)) })

async function orElse<Result>(instead: Result, act: () => Promise<Result>): Promise<Result> {
  try {
    return await act()
  } catch {
    return instead
  }
}
