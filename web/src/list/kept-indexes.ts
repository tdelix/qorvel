import { ascii, concat, hex, randomBytes, u32, type Bytes } from '../crypto/bytes.ts'
import { sha256 } from '../crypto/hash.ts'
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
  /**
   * Forgets those of any source that is not `held`, unless this browser is not of `vault` any more. Of a source that is `known` still, which does not open for now, what the user knew
   * stays.
   */
  keepOnly(vault: Identifier, held: Set<string>, known?: Set<string>): Promise<void>
}

/** Beside each index, those that the user knew: what came and went since is told by the two. Each profile knows its own. */
export type KnownIndexes = {
  /** The one that `profile` knew before the one that is kept, null when that is the same. */
  readKnown(source: string, profile: string): Promise<KeptIndex | null>
  /** Whether the one of `digest` differs from what `profile` knew. Never of a source that is new here. */
  isNew(source: string, profile: string, digest: string): Promise<boolean>
  /** `profile`, one of `profiles`, knows `index` from now on, even when another one came meanwhile. */
  know(vault: Identifier, source: string, profile: string, index: KeptIndex, profiles: string[]): Promise<void>
}

/**
 * Which index is kept of a source, and which one each profile knew when that is not the same one, by their labels. `others` is what the profiles that are not in `by` knew, and those
 * that will be made: null when it is the one that is kept.
 */
type Heard = { now: string | null; others: string | null; by: Record<string, string> }

/** Beside the index of a source, which is under its name alone: what was heard of it, and each of those that some profile knew, by its label. */
const heardOf = (source: string) => [source, 'heard']
/** Names an index without telling its digest, which would tell a list that somebody else has. */
const labelOf = (source: string, digest: string) => hex(sha256(new TextEncoder().encode(`${source} ${digest}`)))

const nonceBytes = 12
const lengthBytes = 4

/**
 * On the disk, under the key that seals the state: the browser uses it and gives it to nobody, so that not even the 24 words open what is there without this browser.
 * Nothing is kept of a browser that is of no vault. It is there to do without the storage for a while: a disk that is full, or that does not answer, fails nothing.
 */
export const indexesOnDisk: KeptIndexes & KnownIndexes = {
  read: (source) => readAt(source, source),

  readKnown: async (source, profile) => {
    const { now, others, by } = await heardHere(source)
    const its = by[profile] ?? others
    return its === null || its === now ? null : readAt([source, its], source)
  },

  isNew: async (source, profile, digest) => {
    const { now, others, by } = await heardHere(source)
    const its = by[profile] ?? others ?? now
    return its !== null && its !== labelOf(source, digest)
  },

  know: (vault, source, profile, index, profiles) =>
    change(vault, source, index, (heard, label) => {
      heard.by[profile] = label
      for (const its of Object.keys(heard.by)) if (!profiles.includes(its)) delete heard.by[its]
      // Nobody is left who knows another one.
      if (profiles.every((its) => its in heard.by)) heard.others = null
    }),

  keep: (vault, source, index) =>
    change(vault, source, index, (heard, label) => {
      // Those that came between two visits are one change for the user, and what came back is none.
      if (heard.now !== label) heard.others ??= heard.now
      heard.now = label
    }),

  keepOnly: (vault, held, known = new Set()) =>
    orElse(undefined, () =>
      inTransaction('readwrite', ['device', 'indexes'], async (store) => {
        if ((await vaultHere(store)) !== vault) return
        const indexes = store('indexes')
        for (const at of await done(indexes.getAllKeys())) {
          const source = (Array.isArray(at) ? at[0] : at) as string
          if (held.has(source)) continue
          if (!known.has(source)) await done(indexes.delete(at))
          else if (at === source) {
            const heard = await done<Heard | undefined>(indexes.get(heardOf(source)))
            if (heard) await settled(indexes, source, heard, { ...heard, others: heard.others ?? heard.now, now: null }, new Map())
            else await done(indexes.delete(at))
          }
        }
      }),
    ),
}

/** Makes of what was heard of `source` what `become` does, given the label of `index`, and keeps the indexes that it names then. */
const change = (vault: Identifier, source: string, index: KeptIndex, become: (heard: Heard, label: string) => void): Promise<void> =>
  orElse(undefined, async () => {
    const key = await inTransaction('readonly', ['device'], async (store) => ((await vaultHere(store)) === vault ? (await readKeptState(store))?.key : undefined))
    if (!key) return
    // It was kept before anything was heard of it, and does not open within a transaction.
    const before = await heardHere(source)
    const label = labelOf(source, index.place.digest)
    const its = new Map([[label, await sealed(index, source, key)]])
    const put = (isKnownKept: boolean) =>
      inTransaction('readwrite', ['device', 'indexes'], async (store) => {
        // The vault may have been left meanwhile, and nothing of it is to stay.
        if ((await vaultHere(store)) !== vault) return
        const indexes = store('indexes')
        const heard = (await done<Heard | undefined>(indexes.get(heardOf(source)))) ?? before
        const next: Heard = { ...heard, by: { ...heard.by } }
        become(next, label)
        await settled(indexes, source, heard, isKnownKept ? next : { now: next.now, others: null, by: {} }, its)
      })
    // Without room for both, the list matters more than what changed in it.
    await put(true).catch(() => put(false))
  })

/** Leaves of `source`, of which `was` was heard, what `heard` names and nothing else: from what is there, or from `given`, by label. */
async function settled(indexes: IDBObjectStore, source: string, was: Heard, heard: Heard, given: Map<string, Bytes>): Promise<void> {
  const last = await done<Bytes | undefined>(indexes.get(source))
  const wanted = new Set([heard.others, ...Object.values(heard.by)].filter((label) => label !== null && label !== heard.now))
  // Those that are not named any more leave their room first.
  for (const at of await done(indexes.getAllKeys(IDBKeyRange.bound([source], [source, []])))) {
    const label = (at as string[])[1]!
    if (label !== 'heard' && !wanted.delete(label)) await done(indexes.delete(at))
  }
  for (const label of wanted) {
    const its = given.get(label!) ?? (label === was.now ? last : undefined)
    if (its) await done(indexes.put(its, [source, label!]))
  }
  const now = heard.now === null ? undefined : given.get(heard.now)
  if (now) await done(indexes.put(now, source))
  else if (heard.now === null) await done(indexes.delete(source))
  await done(indexes.put(heard, heardOf(source)))
}

/** What was heard of `source`. One that was kept before anything was is known to all. */
async function heardHere(source: string): Promise<Heard> {
  const heard = await orElse(undefined, () => inTransaction('readonly', ['indexes'], (store) => done<Heard | undefined>(store('indexes').get(heardOf(source)))))
  if (heard) return heard
  const last = await readAt(source, source)
  return { now: last && labelOf(source, last.place.digest), others: null, by: {} }
}

/** With what the record said of it. */
async function sealed({ place, sealed }: KeptIndex, source: string, key: CryptoKey): Promise<Bytes> {
  const { attachment, key: fileKey, sha256, size, rawSize, digest, madeAt } = place
  const said = new TextEncoder().encode(JSON.stringify([attachment, fileKey, sha256, size, rawSize, digest, madeAt]))
  const nonce = randomBytes(nonceBytes)
  return concat(nonce, new Uint8Array(await crypto.subtle.encrypt(cipher(nonce, source), key, concat(u32(said.length), said, sealed))))
}

const readAt = (at: IDBValidKey, source: string): Promise<KeptIndex | null> =>
  orElse(null, async () => {
    const { key, kept } = await inTransaction('readonly', ['device', 'indexes'], async (store) => ({
      key: (await readKeptState(store))?.key,
      kept: await done<Bytes | undefined>(store('indexes').get(at)),
    }))
    if (!key || !kept) return null
    const content = new Uint8Array(await crypto.subtle.decrypt(cipher(kept.slice(0, nonceBytes), source), key, kept.slice(nonceBytes)))
    const end = lengthBytes + new DataView(content.buffer).getUint32(0)
    const said = JSON.parse(new TextDecoder().decode(content.subarray(lengthBytes, end))) as ConstructorParameters<typeof IndexPlace>
    return { place: new IndexPlace(...said), sealed: content.slice(end) }
  })

const cipher = (nonce: Bytes, source: string) => ({ name: 'AES-GCM', iv: nonce, additionalData: concat(ascii('index '), new TextEncoder().encode(source)) })

async function orElse<Result>(instead: Result, act: () => Promise<Result>): Promise<Result> {
  try {
    return await act()
  } catch {
    return instead
  }
}
