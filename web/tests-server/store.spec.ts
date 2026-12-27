import { createHash, randomBytes } from 'node:crypto'
import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from '../tests/built-page.ts'
import { test } from '../tests/checks.ts'
import { actOn, openPage } from '../tests/page-actions.ts'
import type { Actions } from '../tests/sync/page.ts'
import { withRealServer, type RealServer } from './real-server.ts'

const act = actOn<Actions>()

// What Chromium itself writes for an answer of 400 or more, and for a stream that is cut.
test.use({ expectedProblem: /^Failed to load resource: (the server responded with a status of (400|401|404|409|413) |net::ERR_)/ })

const id = () => randomBytes(16).toString('hex')
const sha256 = (bytes: Buffer) => createHash('sha256').update(bytes).digest()
const u32 = (value: number) => Buffer.from([value >>> 24, value >>> 16, value >>> 8, value])
/** An entry, or the header of a snapshot, as the storage sees it: only what is in the clear is real. */
const entry = (identifier = id(), epoch = 1, tier = 256) => Buffer.concat([Buffer.of(1), u32(epoch), Buffer.from(identifier, 'hex'), randomBytes(24 + tier + 16)]).toString('hex')
const identifiersOf = (entries: string[]) => entries.map((one) => one.slice(10, 42))
/** A keyring of two envelopes, as the storage sees it. */
const keyring = (vault: string, version: number, previous: Buffer = Buffer.alloc(32), epoch = 1) =>
  Buffer.concat([Buffer.of(1), Buffer.from(vault, 'hex'), u32(version), u32(epoch), previous, Buffer.of(0, 2), randomBytes(2 * 121 + 24), u32(272), randomBytes(272 + 64)])

type Vault = {
  vault: string
  held: { bytes: string; epoch: number }
  first: Buffer
  /** What another device asks. */
  other(method: string, path: string, body?: Buffer | object, headers?: Record<string, string>): Promise<Response>
}

/** A page that holds the token of a new vault, whose first keyring is in force. */
async function withVault(page: Page, use: (vault: Vault, server: RealServer) => Promise<void>): Promise<void> {
  await withRealServer(async (server) => {
    await withBuiltPage(
      page,
      'tests/sync',
      async (address) => {
        const vault = id()
        const first = keyring(vault, 1)
        const ask = (method: string, path: string, body?: Buffer | object, headers: Record<string, string> = {}) =>
          fetch(`${address}/api/v1${path}`, {
            method,
            headers: { ...(body && { 'Content-Type': body instanceof Buffer ? 'application/octet-stream' : 'application/json' }), ...headers },
            ...(body && { body: body instanceof Buffer ? new Uint8Array(body) : JSON.stringify(body) }),
          })
        const created = await ask(
          'POST',
          '/vaults',
          { vault, device: id(), recoveryTokenHash: randomBytes(32).toString('base64url'), keyring: first.toString('base64url') },
          { 'X-QorveL-Creation-Code': server.creationCode },
        )
        expect(created.status).toBe(201)
        const { deviceToken } = (await created.json()) as { deviceToken: string }
        await openPage(page, address)
        await act(page, 'hold', deviceToken)
        const other: Vault['other'] = (method, path, body, headers) => ask(method, `/vaults/${vault}${path}`, body, { Authorization: `Bearer ${deviceToken}`, ...headers })
        await use({ vault, held: { bytes: first.toString('hex'), epoch: 1 }, first, other }, server)
      },
      server.api,
    )
  })
}

const readAll = async (page: Page, { vault, held }: Vault, from: string | null = null, limit = 200) => {
  const all: string[] = []
  for (let cursor = from; ; ) {
    const read = (await act(page, 'readSince', vault, held, cursor, limit))!
    all.push(...read.entries)
    cursor = read.cursor
    if (!read.hasMore) return all
  }
}

test('the journal', async ({ page }) => {
  test.setTimeout(120_000)
  await withVault(page, async (one, { log }) => {
    const { vault, held } = one
    const append = (...entries: string[]) => act(page, 'append', vault, held, entries)
    const readSince = async (cursor: string | null, limit = 200) => (await act(page, 'readSince', vault, held, cursor, limit))!

    await test.step('an empty one gives a cursor to come back with', async () => {
      const empty = await readSince(null)
      expect(empty).toMatchObject({ entries: [], hasMore: false, snapshot: null })
      const first = entry()
      expect(await append(first)).toBe(true)
      expect((await readSince(empty.cursor)).entries).toEqual([first])
    })

    const start = (await readSince(null)).cursor
    const sent = Array.from({ length: 7 }, () => entry())
    await test.step('entries come back in order, whatever the pages, and a cursor gives only what came after it', async () => {
      await append(...sent.slice(0, 2))
      await append(...sent.slice(2))
      for (const limit of [200, 3, 1]) expect(await readAll(page, one, start, limit)).toEqual(sent)
      const cut = await readSince(start, 3)
      expect([cut.entries.length, cut.hasMore]).toEqual([3, true])
      expect(await readAll(page, one, cut.cursor)).toEqual(sent.slice(3))
      expect((await readSince((await readSince(start)).cursor)).entries).toEqual([])
    })

    await test.step('what is sent again, after a lost answer, is there once', async () => {
      const extra = entry()
      await append(...sent, extra)
      expect(await readAll(page, one, start)).toEqual([...sent, extra])
    })

    await test.step('a batch is taken whole or not at all', async () => {
      const [fresh, before] = [entry(), await readAll(page, one)]
      await expect(append(fresh, entry(identifiersOf(sent)[0]))).rejects.toThrow('409 entry_exists')
      await expect(append()).rejects.toThrow('400 malformed')
      await expect(append(...Array.from({ length: 101 }, () => entry()))).rejects.toThrow('400 malformed')
      // The page itself may refuse one that long before it is sent.
      await expect(append(entry(id(), 1, 1_048_576))).rejects.toThrow(/413 too_large|refused: length/)
      expect(await readAll(page, one)).toEqual(before)
      await append(fresh, ...Array.from({ length: 99 }, () => entry()))
      expect(await readAll(page, one)).toHaveLength(before.length + 100)
    })

    await test.step('two devices at once lose nothing, and every reader sees one order', async () => {
      const from = (await readAll(page, one)).length
      const [mine, theirs] = [0, 1].map(() => Array.from({ length: 20 }, () => entry())) as [string[], string[]]
      const theirsSent = (async () => {
        for (const each of theirs) expect((await one.other('POST', '/entries', { entries: [Buffer.from(each, 'hex').toString('base64url')] })).status).toBe(200)
      })()
      for (const each of mine) await append(each)
      await theirsSent
      const seen = (await readAll(page, one)).slice(from)
      expect(seen).toHaveLength(40)
      expect(seen.filter((each) => mine.includes(each))).toEqual(mine)
      expect(seen.filter((each) => theirs.includes(each))).toEqual(theirs)
      expect((await readAll(page, one, null, 7)).slice(from)).toEqual(seen)
    })

    await expect(readSince('no such position')).rejects.toThrow('400 cursor_invalid')
    for (const secret of [sent[0]!, Buffer.from(sent[0]!, 'hex').toString('base64url')]) expect(log().includes(secret)).toBe(false)
  })
})

test('attachments, and the snapshot that another device publishes', async ({ page }) => {
  test.setTimeout(120_000)
  await withVault(page, async ({ vault, held, other }) => {
    const [name, size] = [id(), 5 * 1024 * 1024]
    const hash = await act(page, 'putRandomAttachment', vault, name, size)
    expect(await act(page, 'attachmentHash', vault, name)).toBe(hash)
    expect(sha256(Buffer.from(await (await other('GET', `/blobs/${name}`)).arrayBuffer())).toString('hex')).toBe(hash)
    await expect(act(page, 'putRandomAttachment', vault, name, 10)).rejects.toThrow('409 blob_exists')
    expect(await act(page, 'attachmentHash', vault, name)).toBe(hash)
    expect(await act(page, 'attachmentHash', vault, id())).toBeNull()

    await act(page, 'append', vault, held, [entry()])
    const { cursor } = (await act(page, 'readSince', vault, held, null, 200))!
    const header = entry(name)
    expect((await other('POST', '/snapshots', { blob: name, header: Buffer.from(header, 'hex').toString('base64url'), covers: cursor })).status).toBe(204)
    expect((await act(page, 'readSince', vault, held, null, 200))!.snapshot).toEqual({ attachment: name, header, covers: cursor })

    const [last, further] = [id(), 1_000]
    await act(page, 'putRandomAttachment', vault, last, further)
    const latest = entry(last)
    expect((await other('POST', '/snapshots', { blob: last, header: Buffer.from(latest, 'hex').toString('base64url'), covers: cursor })).status).toBe(204)
    expect(await act(page, 'snapshots', vault)).toEqual([{ attachment: last, header: latest, covers: cursor }, { attachment: name, header, covers: cursor }])
  })
})

test('nothing is sent nor given under a vault key that another device changed', async ({ page }) => {
  test.setTimeout(120_000)
  await withVault(page, async ({ vault, held, first, other }) => {
    const [before, waiting] = [entry(), entry()]
    await act(page, 'append', vault, held, [before])
    const { cursor } = (await act(page, 'readSince', vault, held, null, 200))!
    const second = keyring(vault, 2, sha256(first), 2)
    expect((await other('PUT', '/keyring', second, { 'If-Match': '"1"' })).status).toBe(204)
    expect(await act(page, 'append', vault, held, [waiting])).toBe(false)
    expect((await act(page, 'readSince', vault, held, cursor, 200))!.entries).toEqual([])

    const later = entry(id(), 2)
    expect((await other('POST', '/entries', { entries: [Buffer.from(later, 'hex').toString('base64url')] })).status).toBe(200)
    expect(await act(page, 'readSince', vault, held, cursor, 200)).toBeNull()
    const now = { bytes: second.toString('hex'), epoch: 2 }
    expect((await act(page, 'readSince', vault, now, cursor, 200))!.entries).toEqual([later])
    await expect(act(page, 'append', vault, now, [waiting])).rejects.toThrow('RangeError')
    expect(await act(page, 'append', vault, now, [entry(id(), 2)])).toBe(true)
  })
})

test('changes are heard, and heard again after a cut or a new keyring', async ({ page }) => {
  test.setTimeout(120_000)
  await withVault(page, async ({ vault, held, first, other }, { cutStreams, streams }) => {
    const heard = () => act(page, 'heard')
    await act(page, 'listen', vault)
    await expect.poll(heard).toBe(1)
    await act(page, 'append', vault, held, [entry()])
    await expect.poll(heard).toBe(2)
    expect((await other('PUT', '/keyring', keyring(vault, 2, sha256(first)), { 'If-Match': '"1"' })).status).toBe(204)
    await expect.poll(heard).toBe(3)

    cutStreams()
    // One more for the opening, which tells what came while nobody listened.
    await expect.poll(heard, { timeout: 10_000 }).toBe(4)
    expect((await other('POST', '/entries', { entries: [Buffer.from(entry(), 'hex').toString('base64url')] })).status).toBe(200)
    await expect.poll(heard).toBe(5)
    expect(streams()).toBe(1)
    await act(page, 'leave')
    await expect.poll(streams).toBe(0)
  })
})
