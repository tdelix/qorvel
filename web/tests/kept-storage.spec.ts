import type { RequestListener } from 'node:http'
import { join } from 'node:path'
import { expect } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './vault/page.tsx'

const act = actOn<Actions>()
const vault = '0b'.repeat(16)
/** What the page of the tests keeps with its vault, as it is sent. */
const kept = `Bearer ${Buffer.from('0e'.repeat(32), 'hex').toString('base64url')}`

// What Chromium itself writes for a refusal.
test.use({ expectedProblem: /^Failed to load resource: the server responded with a status of 401 / })

test('a browser that is of a vault goes on with its storage when the site opens, and stops once any tab leaves it', async ({ page, context }) => {
  const asked: { path: string; token: string | undefined }[] = []
  let keyring = Buffer.of()
  let listening = 0
  const api: RequestListener = ({ url, headers }, response) => {
    if (url!.endsWith('/changes') && headers.authorization === kept) {
      listening++
      response.on('close', () => listening--)
      return void response.writeHead(200, { 'Content-Type': 'text/event-stream' }).write(': open\n\n')
    }
    asked.push({ path: url!, token: headers.authorization })
    if (headers.authorization !== kept) response.writeHead(401).end(JSON.stringify({ code: 'token_invalid' }))
    else if (url!.endsWith('/keyring')) response.end(keyring)
    else response.end(JSON.stringify({ entries: [], cursor: '1', more: false, snapshot: null }))
  }
  await withBuiltPage(
    page,
    'tests/vault',
    async (address) => {
      await openPage(page, address)
      await act(page, 'openKept')
      expect(asked, 'of no vault, it asks nothing').toEqual([])
      await act(page, 'join', {})
      keyring = Buffer.from(await act(page, 'keyring'), 'hex')

      await page.reload()
      await page.waitForFunction(() => 'actions' in window)
      await act(page, 'openKept')
      expect(asked.map(({ path }) => path.replace(/\?.*/, ''))).toEqual([`/api/v1/vaults/${vault}/keyring`, `/api/v1/vaults/${vault}/entries`])
      expect(new Set(asked.map(({ token }) => token))).toEqual(new Set([kept]))
      expect(await act(page, 'isSending')).toBe(true)
      await expect.poll(() => listening, 'what the others change is told').toBe(1)

      const other = await context.newPage()
      await openPage(other, address)
      await act(other, 'openKept')
      await act(other, 'leave')
      await expect.poll(() => act(page, 'isSending')).toBe(false)
      expect(await act(other, 'isSending')).toBe(false)
      await expect.poll(() => listening).toBe(0)
      const last = asked.length
      for (const one of [page, other]) await one.evaluate(() => dispatchEvent(new Event('online')))
      await act(page, 'openKept')
      expect(asked.length, 'nothing is asked for a vault that was left').toBe(last)
      await other.close()
    },
    api,
  )
})

test('the site itself does so', async ({ page }) => {
  const tokens: (string | undefined)[] = []
  await withBuiltPage(
    page,
    'tests/vault',
    async (address, server) => {
      await openPage(page, address)
      await act(page, 'join', {})
      server.folder = join(import.meta.dirname, '../dist')
      await page.reload()
      await expect.poll(() => tokens).toEqual([kept])
      await expect(page.getByRole('main')).not.toBeEmpty()
    },
    ({ headers }, response) => {
      tokens.push(headers.authorization)
      response.writeHead(401).end(JSON.stringify({ code: 'token_invalid' }))
    },
  )
})

test('a vault left while its storage opens is not gone on with', async ({ page }) => {
  let asked = 0
  await withBuiltPage(
    page,
    'tests/vault',
    async (address) => {
      await openPage(page, address)
      await act(page, 'join', {})
      await act(page, 'leaveWhileOpening')
      expect(await act(page, 'isSending')).toBe(false)
      expect(asked).toBe(0)
    },
    (_, response) => {
      asked++
      response.writeHead(401).end()
    },
  )
})

for (const isDamaged of [true, false]) {
  test(`a browser whose token is ${isDamaged ? 'damaged' : 'gone'} says that it has no access any more, and asks nothing`, async ({ page }) => {
    let asked = 0
    await withBuiltPage(
      page,
      'tests/vault',
      async (address, server) => {
        await openPage(page, address)
        await act(page, 'join', {})
        await act(page, 'write', [{ record: 'profile/p1', field: 'name', value: 'One' }])
        const waiting = await act(page, 'waiting')
        expect(waiting).toBeGreaterThan(0)
        await act(page, 'loseToken', isDamaged)
        server.folder = join(import.meta.dirname, '../dist')
        await page.reload()
        await expect(page.getByText('This browser no longer has access to the vault')).toBeVisible()
        await page.getByRole('button', { name: 'Link again' }).click()
        await expect(page.getByText(/not sent and will be lost/)).toHaveText(new RegExp(`^${waiting} change`))
        const told = page.getByText(/^This browser could not open its vault/)
        await expect(told).toBeHidden()
        await page.evaluate(() => {
          IDBObjectStore.prototype.clear = () => {
            throw new DOMException('full', 'QuotaExceededError')
          }
        })
        await page.getByRole('button', { name: 'Forget the former access and link' }).click()
        await expect(told).toBeVisible()
        await expect(page.getByRole('heading', { level: 1 })).toHaveText('Home')
        expect(asked).toBe(0)
      },
      (_, response) => {
        asked++
        response.writeHead(401).end()
      },
    )
  })
}
