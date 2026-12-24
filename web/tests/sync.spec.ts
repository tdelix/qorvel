import type { RequestListener } from 'node:http'
import { expect } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import { actOn, openPage } from './page-actions.ts'
import type { Actions } from './sync/page.ts'

const act = actOn<Actions>()
const mailbox = '0a'.repeat(16)
const vault = '0b'.repeat(16)
const token = 'A'.repeat(43)
const deviceToken = 'E'.repeat(43)

test('a page that is closed asks nothing more', async ({ page, context }) => {
  let asked = 0
  let left = 0
  const empty: RequestListener = (_, response) => {
    asked++
    response.on('close', () => response.writableFinished || left++)
    // The second ask gets no answer: it is under way when the page goes.
    if (asked === 1) response.writeHead(204).end()
  }
  await withBuiltPage(
    page,
    'tests/sync',
    async (address) => {
      for (const isUnderWay of [false, true]) {
        ;[asked, left] = [0, 0]
        const waiting = await context.newPage()
        await openPage(waiting, address)
        const wait = act(waiting, 'wait', mailbox, 'response').catch(() => 'closed')
        await expect.poll(() => asked).toBe(isUnderWay ? 2 : 1)
        await waiting.close()
        expect(await wait).toBe('closed')
        await expect.poll(() => left).toBe(isUnderWay ? 1 : 0)
        const last = asked
        // Longer than the wait that was running.
        await page.waitForTimeout(isUnderWay ? 5500 : 3000)
        expect(asked).toBe(last)
      }
    },
    empty,
  )
})

test.describe('what is kept', () => {
  // What Chromium writes when the test looks in its cache and finds nothing.
  test.use({ expectedProblem: /ERR_CACHE_MISS/ })

  test('no address and no token stays in the browser', async ({ page, context }) => {
    const seen: string[] = []
    page.on('console', (message) => seen.push(message.text()))
    const api: RequestListener = (request, response) => {
      // Even a storage that asks for it is not kept.
      response.setHeader('Cache-Control', 'public, max-age=3600').setHeader('Set-Cookie', 'kept=1')
      if (request.method === 'POST') response.writeHead(201).end(JSON.stringify({ deviceToken }))
      else if (request.method === 'PUT') response.writeHead(204).end()
      else response.end('sealed')
    }
    await withBuiltPage(
      page,
      'tests/sync',
      async (address) => {
        await openPage(page, address)
        const requests: Record<string, string>[] = []
        page.on('request', async (request) => requests.push(await request.allHeaders()))
        await act(page, 'fill', mailbox, 'commitment', 'mine')
        expect(await act(page, 'wait', mailbox, 'response')).toBe('sealed')
        expect(await act(page, 'enrol', mailbox, token)).toBe(deviceToken)
        expect(await act(page, 'keyring', vault)).toBe(Buffer.from('sealed').toString('hex'))
        expect(await act(page, 'swap', vault, 1, 'ff')).toBe(true)

        await expect.poll(() => requests.length).toBe(5)
        for (const headers of requests) expect(headers['referer'] ?? headers['cookie']).toBeUndefined()
        expect(page.url()).toBe(`${address}/`)
        expect(await context.cookies()).toEqual([])
        const kept = await page.evaluate(async (path) => {
          const cached = await fetch(path, { cache: 'only-if-cached', mode: 'same-origin' }).then(({ status }) => status, () => 'none')
          return [cached, await caches.keys(), await indexedDB.databases(), localStorage.length, sessionStorage.length]
        }, `/api/v1/vaults/${vault}/keyring`)
        expect(kept.slice(1)).toEqual([[], [], 0, 0])
        expect(['none', 504]).toContain(kept[0])
        for (const text of seen) expect(text).not.toMatch(new RegExp(`${mailbox}|${token}|${deviceToken}|Bearer`))
      },
      api,
    )
  })
})
