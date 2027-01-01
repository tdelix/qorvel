import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import type { Actions } from './journal/page.ts'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
const inPage = (page: Page, use: (address: string) => Promise<void>) =>
  withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    await use(address)
  })
const sealed = '0f'.repeat(9)
const done = { left: { files: 0, waiting: 0, sentWithFile: 0 }, entries: 3, isNamed: true, sealed }

test('a file that the storage forgot before its entry came is sent again by itself, and all that waits goes with it', async ({ page }) => {
  await inPage(page, async () => {
    for (const meanwhile of ['nothing', 'key', 'clock'] as const) {
      expect(await act(page, 'fileForgotten', meanwhile), meanwhile).toEqual({ ...done, end: 'done', kept: { files: 0, waiting: 0 } })
    }
  })
})

test('wherever that is cut, the file is kept as long as its entry waits, and the next exchange ends it', async ({ page }) => {
  test.setTimeout(120_000)
  await inPage(page, async () => {
    for (const meanwhile of ['nothing', 'key'] as const) {
      let at = 1
      for (; ; at++) {
        const { end, kept, ...then } = await act(page, 'fileForgotten', meanwhile, at)
        expect(then, `${meanwhile}, cut at the step ${at}`).toEqual(done)
        if (end === 'done') break
        expect(end).toBe('cut')
        expect(kept, `${meanwhile}, cut at the step ${at}`).toEqual(kept.waiting === 0 ? { files: 0, waiting: 0 } : { files: 1, waiting: 3 })
      }
      expect(at).toBeGreaterThan(20)
    }
  })
})

test('an entry that was sent names its file no more: a branch that loses has it sent again though the file was deleted since', async ({ page }) => {
  await inPage(page, async () => {
    expect(await act(page, 'fileDeletedSince')).toEqual({ entries: 1, waiting: 0 })
  })
})

test('a source whose file is there already gets another name without naming that file, which another device may have deleted', async ({ page }) => {
  await inPage(page, async () => {
    const { requests, file, second, ...end } = await act(page, 'renamedOnceSent')
    expect(requests).toEqual([[file], [], [second]])
    expect(end).toEqual({ entries: 4, waiting: 0 })
  })
})

const back = { out: 'leftOut', end: null, left: { files: 0, waiting: 0 }, kept: ['waiting'], named: ['waiting'], sealed, isRead: true }

test('a browser that lost its place, then has one again by the words, sends the file that waited with its entry, and keeps no other', async ({ page }) => {
  await inPage(page, async () => {
    expect(await act(page, 'filesThenBack', false)).toEqual({ ...back, isCut: false, issue: null })
  })
})

test('one that was away for long sends the file too', async ({ page }) => {
  await inPage(page, async () => {
    // It tells what it had not sent as it wrote it, the file that was replaced with it.
    const both = ['replaced', 'waiting']
    const { kept, named, ...end } = await act(page, 'filesThenBack', true)
    expect({ kept: kept.sort(), named: named.sort() }).toEqual({ kept: both, named: both })
    expect(end).toEqual({ isCut: false, out: 'leftOut', issue: null, end: null, left: back.left, sealed, isRead: true })
  })
})

test.describe('a return that is cut', () => {
  // The disk is cut there as everything else.
  test.use({ expectedProblem: /^What the storage refuses was not kept Cut$/ })

  test('wherever its return is cut, the file leaves with its entry', async ({ page }) => {
    test.setTimeout(120_000)
    await inPage(page, async () => {
      let at = 1
      for (let isCut = true; isCut; at++) {
        const { issue: _, ...end } = await act(page, 'filesThenBack', false, at)
        ;({ isCut } = end)
        expect(end, `cut at the step ${at}`).toEqual({ ...back, isCut })
      }
      expect(at).toBeGreaterThan(20)
    })
  })
})

test('a browser without room for the file keeps nothing of its source', async ({ page }) => {
  await inPage(page, async () => {
    expect(await act(page, 'fileWithoutRoom')).toEqual({ end: 'QuotaExceededError', waiting: 0, fields: 0 })
  })
})

test('a browser of a site that kept no file has all of its vault still', async ({ page }) => {
  await inPage(page, async (address) => {
    await act(page, 'fill')
    const before = await act(page, 'sizes')
    await act(page, 'withoutFiles')
    await openPage(page, address)
    expect(await act(page, 'unsent')).toMatchObject({ counters: [2, 3] })
    expect(await act(page, 'sizes')).toEqual({ ...before, files: 0 })
  })
})
