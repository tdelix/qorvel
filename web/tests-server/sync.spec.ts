import { createHash, randomBytes } from 'node:crypto'
import { expect } from '@playwright/test'
import vectors from '../../spec/crypto/vectors-v1.json' with { type: 'json' }
import { withBuiltPage } from '../tests/built-page.ts'
import { test } from '../tests/checks.ts'
import { actOn, openPage } from '../tests/page-actions.ts'
import type { Actions } from '../tests/sync/page.ts'
import { withRealServer } from './real-server.ts'

const act = actOn<Actions>()
const [first, second, third] = vectors.keyring as [(typeof vectors.keyring)[0], (typeof vectors.keyring)[0], (typeof vectors.keyring)[0]]
const { vault } = first
const recovery = '0'.repeat(32)
const devicesOf = ({ readers }: { readers: { id: string }[] }) => readers.map(({ id }) => id).filter((id) => id !== recovery)
const tv = devicesOf(first)[0]!
const newcomer = devicesOf(second).find((id) => id !== tv)!

const fromHex = (text: string) => Buffer.from(text, 'hex')
const newToken = () => randomBytes(32).toString('base64url')
const hashOf = (token: string) => createHash('sha256').update(Buffer.from(token, 'base64url')).digest('base64url')

// What Chromium itself writes for an answer of 400 or more: here a slot filled too soon or twice, the token used twice, a version there is not, a swap too late.
test.use({ expectedProblem: /^Failed to load resource: the server responded with a status of (401|404|409|412) / })

test('a browser is paired through the mailbox, then reads and replaces the keyring', async ({ page }) => {
  test.setTimeout(120_000)
  await withRealServer(async ({ creationCode, api, log }) => {
    await withBuiltPage(
      page,
      'tests/sync',
      async (address) => {
        const mailbox = randomBytes(16).toString('hex')
        const enrolmentToken = newToken()
        let tvToken = ''
        /** What the TV asks, that shows the code and lets the browser in. */
        const asTv = async (method: string, path: string, body: Buffer | object, headers: Record<string, string> = {}) => {
          const isJson = !(body instanceof Buffer)
          const response = await fetch(`${address}/api/v1${path}`, {
            method,
            headers: { ...(tvToken && { Authorization: `Bearer ${tvToken}` }), 'Content-Type': isJson ? 'application/json' : 'application/octet-stream', ...headers },
            body: isJson ? JSON.stringify(body) : new Uint8Array(body),
          })
          expect(response.ok, `${method}: ${response.status}`).toBe(true)
          return response.text()
        }

        const created = await asTv(
          'POST',
          '/vaults',
          { vault, device: tv, recoveryTokenHash: hashOf(newToken()), keyring: fromHex(first.sealed).toString('base64url') },
          { 'X-QorveL-Creation-Code': creationCode },
        )
        tvToken = JSON.parse(created).deviceToken
        await asTv('POST', `/vaults/${vault}/pairing`, { mailbox })

        await openPage(page, address)
        await act(page, 'fill', mailbox, 'commitment', 'commitment of the browser')
        await expect(act(page, 'fill', mailbox, 'reveal', 'too soon')).rejects.toThrow('409 slot_out_of_order')
        const empty = page.waitForResponse((response) => response.status() === 204 && response.url().endsWith('/response'))
        const answered = act(page, 'wait', mailbox, 'response')
        await empty
        await asTv('PUT', `/pairing/${mailbox}/response`, Buffer.from('response of the TV'))
        expect(await answered).toBe('response of the TV')
        await act(page, 'fill', mailbox, 'reveal', 'reveal of the browser')
        await expect(act(page, 'fill', mailbox, 'reveal', 'another')).rejects.toThrow('409 slot_taken')

        const notYet = page.waitForResponse((response) => response.status() === 202 && response.url().endsWith('/enrolment'))
        const enrolled = act(page, 'enrol', mailbox, enrolmentToken)
        await notYet
        // Long enough for the waits to have reached their longest.
        await page.waitForTimeout(10_000)
        await asTv('PUT', `/vaults/${vault}/keyring`, fromHex(second.sealed), { 'If-Match': '"1"' })
        await asTv('PUT', `/vaults/${vault}/pairing/${mailbox}/approval`, { device: newcomer, enrolmentTokenHash: hashOf(enrolmentToken) })
        const approved = Date.now()
        const deviceToken = await enrolled
        expect(Date.now() - approved).toBeLessThan(6000)

        expect(await act(page, 'keyring', vault)).toBe(second.sealed)
        expect(await act(page, 'keyringVersion', vault, 1)).toBe(first.sealed)
        expect(await act(page, 'keyringVersion', vault, 3)).toBeNull()
        expect(await act(page, 'swap', vault, 1, third.sealed)).toBe(false)
        expect(await act(page, 'swap', vault, 2, third.sealed)).toBe(true)
        // It named the browser no more: its token went with its place, and the TV reads what it wrote.
        await expect(act(page, 'keyring', vault)).rejects.toThrow('401 token_invalid')
        const inForce = await fetch(`${address}/api/v1/vaults/${vault}/keyring`, { headers: { Authorization: `Bearer ${tvToken}` } })
        expect(Buffer.from(await inForce.arrayBuffer()).toString('hex')).toBe(third.sealed)
        await expect(act(page, 'enrol', mailbox, enrolmentToken)).rejects.toThrow('401 token_invalid')

        // Given up here, it is gone for the TV at once, and nobody finds in the log what closes one.
        const closeTokens: string[] = []
        page.on('request', (request) => void (request.method() === 'DELETE' && closeTokens.push(request.headers()['authorization']!.replace('Bearer ', ''))))
        for (const isWaiting of [false, true]) {
          const another = randomBytes(16).toString('hex')
          await asTv('POST', `/vaults/${vault}/pairing`, { mailbox: another })
          await act(page, 'giveUp', another, isWaiting)
          await expect.poll(async () => (await fetch(`${address}/api/v1/pairing/${another}/commitment`)).status).toBe(404)
        }
        expect(closeTokens).toHaveLength(2)
        for (const closeToken of closeTokens) expect(log().includes(closeToken)).toBe(false)

        const unknown = randomBytes(16).toString('hex')
        await expect(act(page, 'wait', unknown, 'response')).rejects.toThrow('404 not_found')
        await expect(act(page, 'enrol', unknown, enrolmentToken)).rejects.toThrow('401 token_invalid')

        expect(log()).toContain('/pairing/{mailbox}/enrolment')
        for (const [name, value] of Object.entries({ mailbox, enrolmentToken, deviceToken, tvToken, creationCode })) expect(log().includes(value), name).toBe(false)
      },
      api,
    )
  })
})
