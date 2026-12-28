import { createHash, randomBytes } from 'node:crypto'
import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from '../tests/built-page.ts'
import { test } from '../tests/checks.ts'
import type { Actions } from '../tests/journal/page.ts'
import { actOn, openPage } from '../tests/page-actions.ts'
import { withRealServer } from './real-server.ts'

const act = actOn<Actions>()
const vault = '0b'.repeat(16)

// What Chromium itself writes for an answer of 400 or more, and for one that is lost.
test.use({ expectedProblem: /^Failed to load resource: (the server responded with a status of (401|404|409|412) |net::ERR_)/ })

type Device = {
  /** Has another device change the vault key, and gives the keyring that says so. */
  changeKey(): Promise<string>
  /** Has the 24 words change it, as if that device had not: their token puts another branch in force. */
  takeBack(): Promise<string>
  /** What the server answered to each sending. */
  sent: string[]
  /** Gives the phone its token, and what the server answers to whoever asks for the keyring with it. */
  asPhone(): Promise<() => Promise<number>>
}

/** A page that is the first device of a new vault. */
async function withDevice(page: Page, use: (device: Device) => Promise<void>): Promise<void> {
  await withRealServer(async ({ api, creationCode }) => {
    await withBuiltPage(
      page,
      'tests/journal',
      async (address) => {
        await openPage(page, address)
        const keyring = Buffer.from(await act(page, 'begin'), 'hex')
        const recoveryToken = randomBytes(32)
        const recoveryTokenHash = createHash('sha256').update(recoveryToken).digest('base64url')
        const created = await fetch(`${address}/api/v1/vaults`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'X-QorveL-Creation-Code': creationCode },
          body: JSON.stringify({ vault, device: 'd1'.repeat(16), recoveryTokenHash, keyring: keyring.toString('base64url') }),
        })
        expect(created.status).toBe(201)
        const { deviceToken } = (await created.json()) as { deviceToken: string }
        await act(page, 'hold', Buffer.from(deviceToken, 'base64url').toString('hex'))
        const sent: string[] = []
        page.on('response', async (response) => {
          if (response.request().method() === 'POST' && response.url().endsWith('/entries')) sent.push(response.ok() ? 'taken' : (await response.json()).code)
        })
        let inForce = keyring
        const change = async (by: 'phone' | 'words', token: string) => {
          const next = await act(page, 'nextKeyring', by)
          // Both follow the first one. The words may, whatever came after it, once they say what they saw in force.
          const hash = createHash('sha256').update(inForce).digest('base64url')
          const headers = { Authorization: `Bearer ${token}`, 'Content-Type': 'application/octet-stream', 'If-Match': '"1"', ...(by === 'words' && { 'X-QorveL-Keyring-Hash': hash }) }
          expect((await fetch(`${address}/api/v1/vaults/${vault}/keyring`, { method: 'PUT', headers, body: new Uint8Array(Buffer.from(next, 'hex')) })).status).toBe(204)
          inForce = Buffer.from(next, 'hex')
          return next
        }
        const asPhone = async () => {
          const added = await fetch(`${address}/api/v1/vaults/${vault}/devices`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${recoveryToken.toString('base64url')}` },
            body: JSON.stringify({ device: 'd2'.repeat(16) }),
          })
          expect(added.status).toBe(201)
          const { deviceToken: token } = (await added.json()) as { deviceToken: string }
          return async () => (await fetch(`${address}/api/v1/vaults/${vault}/keyring`, { headers: { Authorization: `Bearer ${token}` } })).status
        }
        await use({ asPhone, changeKey: () => change('phone', deviceToken), takeBack: () => change('words', recoveryToken.toString('base64url')), sent })
      },
      api,
    )
  })
}

test('the server refuses entries whose key changed on their way, and has them once, sealed again', async ({ page }) => {
  test.setTimeout(120_000)
  await withDevice(page, async ({ changeKey, sent }) => {
    await act(page, 'write', 1)
    expect(await act(page, 'exchange')).toBeNull()
    await act(page, 'write', 2)
    await act(page, 'write', 3)
    let next = ''
    // The page has just checked that the keyring is the one it holds.
    await page.route('**/entries', async (route) => {
      next ||= await changeKey()
      await route.continue()
    })
    expect(await act(page, 'exchange')).toBeNull()
    await expect.poll(() => sent).toEqual(['taken', 'epoch_older', 'taken'])
    expect(await act(page, 'readReal', next)).toEqual({ read: [[1, 'r1'], [2, 'r2'], [3, 'r3']], isKeyringKept: true, waiting: 0, repeated: 0, isStateWhole: true })
  })
})

test('entries whose answer was lost are read back, and not sent again under the next key', async ({ page }) => {
  test.setTimeout(120_000)
  await withDevice(page, async ({ changeKey, sent }) => {
    await act(page, 'write', 1)
    await page.route('**/entries', async (route) => {
      await route.fetch()
      await route.abort()
    })
    await expect(act(page, 'exchange')).rejects.toThrow('the storage did not answer')
    await page.unroute('**/entries')
    const next = await changeKey()
    await act(page, 'write', 2)
    expect(await act(page, 'exchange')).toBeNull()
    await expect.poll(() => sent).toEqual(['taken'])
    expect(await act(page, 'readReal', next)).toEqual({ read: [[1, 'r1'], [2, 'r2']], isKeyringKept: true, waiting: 0, repeated: 0, isStateWhole: true })
  })
})

test('what was sent on a branch that the 24 words gave up is sent again on theirs, once', async ({ page }) => {
  test.setTimeout(120_000)
  await withDevice(page, async ({ changeKey, takeBack, sent }) => {
    await act(page, 'write', 1)
    expect(await act(page, 'exchange')).toBeNull()
    await changeKey()
    await act(page, 'write', 2)
    expect(await act(page, 'exchange')).toBeNull()
    await act(page, 'write', 3)
    const next = await takeBack()
    expect(await act(page, 'exchange')).toBeNull()
    await expect.poll(() => sent).toEqual(['taken', 'taken', 'taken'])
    expect(await act(page, 'readReal', next)).toEqual({ read: [[1, 'r1'], [2, 'r2'], [3, 'r3']], isKeyringKept: true, waiting: 0, repeated: 0, isStateWhole: true })
  })
})

test('a device taken out from the site has no access to the server any more, and reads nothing of what comes next', async ({ page }) => {
  test.setTimeout(120_000)
  await withDevice(page, async ({ asPhone, sent }) => {
    await act(page, 'write', 1)
    expect(await act(page, 'exchange')).toBeNull()
    const askAsPhone = await asPhone()
    expect(await askAsPhone()).toBe(200)
    await act(page, 'write', 2)
    // The answer to the first keyring that is sent is lost: it is not signed twice.
    await page.route('**/keyring', async (route) => {
      if (route.request().method() !== 'PUT') return route.continue()
      await route.fetch()
      await route.abort()
    })
    await expect(act(page, 'revokeReal')).rejects.toThrow('the storage did not answer')
    await page.unroute('**/keyring')
    expect(await askAsPhone()).toBe(401)
    expect(sent).toEqual(['taken'])
    expect(await act(page, 'exchange')).toBeNull()
    await expect.poll(() => sent).toEqual(['taken', 'taken'])
    expect(await act(page, 'afterRevokingReal')).toMatchObject({ isLast: true, version: 2, epoch: 2, byHere: true, refusal: 'recipients', readByPhone: ['here 1'], readByTablet: ['here 1', 'here 2'], pending: 0, waiting: 0, isKeyringKept: true, snapshot: { by: 'here', epoch: 2, covered: { here: { max: 2, gaps: [] } }, isStateWhole: true } })
  })
})
