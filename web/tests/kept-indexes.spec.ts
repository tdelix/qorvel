import { expect, type Page } from '@playwright/test'
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import type { Actions } from './journal/page.ts'
import { actOn, openPage } from './page-actions.ts'

const act = actOn<Actions>()
const inVault = (page: Page, use: (address: string) => Promise<void>) =>
  withBuiltPage(page, 'tests/journal', async (address) => {
    await openPage(page, address)
    await act(page, 'fill')
    await use(address)
  })
const place = ['ab'.repeat(16), 'a digest', 9]

test('an index is there at the next load, sealed, and opens for its own source alone', async ({ page }) => {
  await inVault(page, async (address) => {
    await act(page, 'keepIndex', 'other', 'Channel one')
    await openPage(page, address)
    expect(await act(page, 'readIndex', 'other')).toEqual(['Channel one', ...place])
    expect(await act(page, 'readIndex', 'main')).toEqual(['an index', ...place])
    expect((await act(page, 'onDisk')).filter((text) => /Channel|an index|a key|a digest/.test(text))).toEqual([])
    await act(page, 'moveIndex', 'other', 'main')
    expect(await act(page, 'readIndex', 'main')).toBeNull()
    await act(page, 'keepOnlyIndexes', ['main', 'gone'])
    expect(await act(page, 'readIndex', 'other')).toBeNull()
    expect(await act(page, 'sizes')).toMatchObject({ indexes: 1 })
  })
})

test('a page that is still of a vault that was left neither keeps nor erases a thing in the next one', async ({ page }) => {
  await inVault(page, async () => {
    await act(page, 'indexesOfAnother', 'main')
    expect(await act(page, 'readIndex', 'main')).toEqual(['an index', ...place])
    await act(page, 'indexesOfAnother', 'other')
    expect(await act(page, 'sizes')).toMatchObject({ indexes: 1 })
  })
})

test('nothing is kept once the vault is left, and a browser without room does without', async ({ page }) => {
  await inVault(page, async () => {
    await act(page, 'refuseIndexes')
    await act(page, 'keepIndex', 'other', 'Channel one')
    expect(await act(page, 'readIndex', 'other')).toBeNull()
    expect(await act(page, 'readIndex', 'main')).toEqual(['an index', ...place])
  })
  await inVault(page, async () => {
    await act(page, 'keepIndexWhileLeaving', 'main')
    expect(await act(page, 'sizes')).toMatchObject({ device: 0, indexes: 0 })
  })
  await inVault(page, async () => {
    await act(page, 'leave', [2, 3])
    await act(page, 'keepIndex', 'main', 'Channel one')
    expect(await act(page, 'sizes')).toMatchObject({ device: 0, indexes: 0 })
    expect(await act(page, 'readIndex', 'main')).toBeNull()
  })
})

test('a browser that kept its vault under a former version of the site has all of it still', async ({ page }) => {
  await inVault(page, async (address) => {
    const before = await act(page, 'sizes')
    await act(page, 'asBefore')
    await openPage(page, address)
    expect(await act(page, 'unsent')).toMatchObject({ counters: [2, 3] })
    expect(await act(page, 'sizes')).toEqual({ ...before, indexes: 0, files: 0 })
    await act(page, 'keepIndex', 'main', 'Channel one')
    expect(await act(page, 'readIndex', 'main')).toEqual(['Channel one', ...place])
  })
})
