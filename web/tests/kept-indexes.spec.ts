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
    expect(await act(page, 'sizes')).toMatchObject({ indexes: 2 })
  })
})

test('a page that is still of a vault that was left neither keeps nor erases a thing in the next one', async ({ page }) => {
  await inVault(page, async () => {
    await act(page, 'indexesOfAnother', 'main')
    expect(await act(page, 'readIndex', 'main')).toEqual(['an index', ...place])
    await act(page, 'indexesOfAnother', 'other')
    expect(await act(page, 'sizes')).toMatchObject({ indexes: 2 })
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

test('what the user knew stays beside what came since, sealed, until it is settled', async ({ page }) => {
  await inVault(page, async (address) => {
    expect(await act(page, 'isNewIndex', 'main', 'a digest')).toBe(false)
    expect(await act(page, 'isNewIndex', 'main', 'second')).toBe(true)
    expect(await act(page, 'isNewIndex', 'other', 'second'), 'a source that is new here').toBe(false)
    await act(page, 'keepIndex', 'main', 'Channel two', 'second')
    await act(page, 'keepIndex', 'main', 'Channel three', 'third')
    await openPage(page, address)
    expect(await act(page, 'readFormerIndex', 'main')).toBe('an index')
    expect(await act(page, 'isNewIndex', 'main', 'third')).toBe(true)
    expect((await act(page, 'onDisk')).filter((text) => /Channel|an index|a key|a digest/.test(text))).toEqual([])
    // Another one came since what was answered for: that one is what is known.
    await act(page, 'knowIndex', 'main', 'Channel two', 'second')
    expect(await act(page, 'readFormerIndex', 'main')).toBe('Channel two')
    await act(page, 'knowIndex', 'main', 'Channel three', 'third')
    expect(await act(page, 'readFormerIndex', 'main')).toBeNull()
    expect(await act(page, 'isNewIndex', 'main', 'third')).toBe(false)
    // What comes back is no change.
    await act(page, 'keepIndex', 'main', 'Channel four', 'fourth')
    await act(page, 'keepIndex', 'main', 'Channel three', 'third')
    expect(await act(page, 'readFormerIndex', 'main')).toBeNull()
    // Nor is the disk left with those that nobody asks for any more: there is that one, and what was heard.
    expect(await act(page, 'sizes')).toMatchObject({ indexes: 2 })
    await act(page, 'keepIndex', 'main', 'Channel four', 'fourth')
    // It does not open for now: what was known is there for when it does.
    await act(page, 'keepOnlyIndexes', ['other'], ['main'])
    expect(await act(page, 'readIndex', 'main')).toBeNull()
    await act(page, 'keepIndex', 'main', 'Channel five', 'fifth')
    expect(await act(page, 'readFormerIndex', 'main')).toBe('Channel three')
    await act(page, 'keepOnlyIndexes', ['other'])
    expect(await act(page, 'sizes')).toMatchObject({ indexes: 0 })
  })
})

test('each profile knows its own, and one that is made later what the others know', async ({ page }) => {
  await inVault(page, async () => {
    const both = ['one', 'two']
    await act(page, 'keepIndex', 'main', 'Channel two', 'second')
    await act(page, 'knowIndex', 'main', 'Channel two', 'second', 'one', both)
    expect(await act(page, 'readFormerIndex', 'main', 'one')).toBeNull()
    expect(await act(page, 'readFormerIndex', 'main', 'two')).toBe('an index')
    await act(page, 'keepIndex', 'main', 'Channel three', 'third')
    expect(await act(page, 'readFormerIndex', 'main', 'one')).toBe('Channel two')
    expect(await act(page, 'readFormerIndex', 'main', 'two')).toBe('an index')
    // Taking the answer back.
    await act(page, 'knowIndex', 'main', 'Channel three', 'third', 'one', both)
    await act(page, 'knowIndex', 'main', 'Channel two', 'second', 'one', both)
    expect(await act(page, 'readFormerIndex', 'main', 'one')).toBe('Channel two')
    for (const profile of both) await act(page, 'knowIndex', 'main', 'Channel three', 'third', profile, both)
    expect(await act(page, 'isNewIndex', 'main', 'third', 'made later')).toBe(false)
    expect(await act(page, 'sizes')).toMatchObject({ indexes: 2 })
  })
})

test('a browser without room for both keeps the list rather than what changed in it', async ({ page }) => {
  await inVault(page, async () => {
    await act(page, 'refuseFormerIndexes')
    await act(page, 'keepIndex', 'main', 'Channel two', 'second')
    expect(await act(page, 'readIndex', 'main')).toEqual(['Channel two', place[0], 'second', place[2]])
    expect(await act(page, 'readFormerIndex', 'main')).toBeNull()
  })
})

test('two tabs that read the same list at once leave what the user knew', async ({ page }) => {
  await inVault(page, async () => {
    await act(page, 'keepIndexTwice', 'main', 'Channel two', 'second')
    expect(await act(page, 'readFormerIndex', 'main')).toBe('an index')
  })
})
