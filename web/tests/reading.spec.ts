import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import vectors from '../../spec/crypto/vectors-v1.json' with { type: 'json' }
import { withBuiltPage } from './built-page.ts'
import { test } from './checks.ts'
import type { Actions } from './journal/page.ts'
import { actOn, openPage } from './page-actions.ts'

type Written = { fields: object[]; entries: object[] }
const { merges } = JSON.parse(readFileSync(join(import.meta.dirname, '../../spec/sync/merge-v1.json'), 'utf8')) as { merges: (Written & { name: string; batches: Written[] })[] }

const { laterKey } = vectors

const act = actOn<Actions>()
const withPage = (page: Page, use: (address: string) => Promise<void>) =>
  withBuiltPage('tests/journal', async (address) => {
    await openPage(page, address)
    await use(address)
  })
const sorted = (written: object[]) => written.map((one) => JSON.stringify(Object.entries(one).sort())).sort()
const name = (time: number, value: string, record = 'channel_meta/S/one') => ({ record, field: 'name', value, clock: `${String(time).padStart(15, '0')}:0000000000:phone` })

test('a journal merges as the cases that every device answers say, however often it is read', async ({ page }) => {
  test.setTimeout(60_000)
  await withPage(page, async () => {
    for (const { name, batches, fields, entries } of merges) {
      const { warnings, once, twice } = await act(page, 'merge', batches)
      expect(warnings, name).toEqual([])
      expect([sorted(once.fields), sorted(once.entries)], name).toEqual([sorted(fields), sorted(entries)])
      expect(twice, name).toEqual(once)
    }
    expect(merges.length).toBeGreaterThan(15)
  })
})

test('the state is there at the next load, and nothing on the disk tells what it says', async ({ page }) => {
  await withPage(page, async (address) => {
    const { fields } = await act(page, 'read', [[1, [name(1, 'Shown to nobody')]]])
    await act(page, 'gesture', [{ record: 'channel_meta/S/two', field: 'name', value: 'Shown to nobody either' }])
    await page.goto('about:blank')
    await openPage(page, address)
    const now = await act(page, 'inState')
    expect(now.fields).toHaveLength(2)
    expect(now.fields).toContainEqual(fields[0])
    const disk = await act(page, 'onDisk')
    expect(disk.length).toBeGreaterThan(20)
    expect(disk.filter((text) => text.includes('Shown') || text.includes('channel_meta'))).toEqual([])
  })
})

test('one number counts once, and what a device keeps back is told', async ({ page }) => {
  await withPage(page, async () => {
    const twice = await act(page, 'read', [[1, [name(1, 'first')]], [1, [name(2, 'second')]]])
    expect(twice.warnings).toEqual(['twoEntriesOfOneNumber'])
    expect(twice.fields).toMatchObject([{ value: 'first' }])
    expect((await act(page, 'read', [[1, []], [3, [name(1, 'third')]]])).warnings).toEqual(['missingEntry'])
    expect((await act(page, 'read', [[3, []], [1, []], [2, []]])).warnings).toEqual([])
  })
})

test('a setting of a device alone, or of no known name, is left out', async ({ page }) => {
  await withPage(page, async () => {
    const said = [{ ...name(1, 'low'), record: 'setting/render_level', field: 'value' }, { ...name(1, 'x'), record: 'setting/P/later', field: 'value' }, name(1, 'kept')]
    expect((await act(page, 'read', [[1, said]])).fields).toMatchObject([{ value: 'kept' }])
    expect(await act(page, 'gesture', [{ record: 'setting/render_level', field: 'value', value: 'low' }])).toBe('RangeError')
  })
})

test('what another device wrote on a branch that lost stays', async ({ page }) => {
  await withPage(page, async () => {
    // Its entry is sealed for a key that nobody of the household has any more.
    expect(await act(page, 'readOnLostBranch')).toEqual({ warnings: ['refusedEntry'], names: ['here', 'theirs'] })
  })
})

test('an unknown author has the keyring read again, and its entry waits for the one that admits it', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'readUnknown', true)).toEqual({ warnings: [], names: ['phone', 'tablet'] })
    expect(await act(page, 'readUnknown', false)).toEqual({ warnings: ['refusedEntry'], names: ['phone'] })
  })
})

test('what is under a later vault key waits, and is read once a keyring has it, as the cases that every device answers say', async ({ page }) => {
  await withPage(page, async () => {
    for (const case_ of laterKey) {
      const steps = case_.steps.map(({ from, read, refused, waits }) => ({ from, read: read.map(({ author, counter }) => `${author} ${counter}`).sort(), refused, waits, isSaid: waits !== null }))
      expect(await act(page, 'laterCase', case_), case_.name).toEqual(steps)
    }
    expect(laterKey.length).toBeGreaterThan(2)
  })
})

test('nothing stops for an entry of a later vault key: the rest is read, what is written here is sent, and it is said', async ({ page }) => {
  await withPage(page, async () => {
    const waiting = { issue: null, warnings: ['missingEntry', 'laterKey'], names: ['after', 'before', 'here'] }
    const done = { issue: null, warnings: [], names: ['after', 'before', 'here', 'under the later key'], position: '4' }
    expect(await act(page, 'laterEntry', 'afterwards')).toMatchObject([waiting, waiting, done])
    expect(await act(page, 'laterEntry', 'duringTheReading'), 'the keyring is asked for once more before anything waits').toMatchObject([{ ...done, position: '3' }])
  })
})

test('a snapshot under a later vault key waits too, and is not taken for a refused one', async ({ page }) => {
  await withPage(page, async () => {
    const [waiting, done] = await act(page, 'laterSnapshot')
    expect(waiting).toMatchObject({ issue: null, names: ['after', 'here'], downloads: 0 })
    expect(waiting!.warnings.sort()).toEqual(['laterKey', 'missingEntry'])
    expect(done).toMatchObject({ issue: null, warnings: [], names: ['after', 'from the snapshot', 'here'], downloads: 1 })
  })
})

test('what waits is forgotten when the journal is to be read from its start', async ({ page }) => {
  await withPage(page, async () => {
    for (const by of ['cursor', 'branch'] as const) {
      expect(await act(page, 'laterForgotten', by), by).toEqual({ before: { epoch: 3, position: null }, asked: 'null', now: null })
    }
  })
})

test('a change made here wins over all that was read, even from a clock that is ahead', async ({ page }) => {
  await withPage(page, async () => {
    const ahead = Date.now() + 1_000_000_000
    await act(page, 'read', [[1, [name(ahead, 'ahead'), { record: 'favorites/P', element: 'channel/S/one', tag: name(1, '').clock, removedAt: ahead + 5 }]]])
    await act(page, 'gesture', [{ record: 'channel_meta/S/one', field: 'name', value: 'here' }, { record: 'favorites/P', element: 'channel/S/two', isIn: true }])
    const { fields, entries } = await act(page, 'inState')
    expect(fields).toMatchObject([{ value: 'here' }])
    expect(Number(fields[0]!.clock.slice(0, 15))).toBeGreaterThanOrEqual(ahead + 5)
    expect(entries).toHaveLength(2)
  })
})

test('an element is added once, and taken out whatever added it', async ({ page }) => {
  await withPage(page, async () => {
    const favourite = { record: 'favorites/P', element: 'channel/S/one' }
    await act(page, 'read', [[1, [{ ...favourite, tag: name(1, '').clock, removedAt: null }, { ...favourite, tag: name(2, '').clock, removedAt: null }]]])
    await act(page, 'gesture', [{ ...favourite, isIn: true }])
    expect((await act(page, 'unsent')).counters).toEqual([])
    await act(page, 'gesture', [{ ...favourite, isIn: false }])
    expect((await act(page, 'inState')).entries.map(({ removedAt }) => removedAt)).toEqual([expect.any(Number), expect.any(Number)])
    expect((await act(page, 'unsent')).records).toHaveLength(2)
  })
})

test('nothing is written under a clock more than 5 minutes from that of the storage', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'writeSkewed', 299_000)).toEqual({ end: 'kept', waiting: 1, fields: 1 })
    expect(await act(page, 'writeSkewed', -300_000)).toEqual({ end: 'kept', waiting: 1, fields: 1 })
    expect(await act(page, 'writeSkewed', 301_000)).toEqual({ end: 'WrongClock', waiting: 0, fields: 0 })
    expect(await act(page, 'writeSkewed', -301_000)).toEqual({ end: 'WrongClock', waiting: 0, fields: 0 })
  })
})

test('a device that lost the time writes and reads nothing, and reads all once it has it back', async ({ page }) => {
  await withPage(page, async () => {
    await page.evaluate(() => void Object.assign(window, { rightNow: Date.now, was: (Date.now = () => 1000) }))
    await expect(act(page, 'read', [[1, [name(1, 'one')]]])).rejects.toThrow('WrongClock')
    expect(await act(page, 'inState')).toEqual({ fields: [], entries: [] })
    expect(await act(page, 'gesture', [{ record: 'channel_meta/S/one', field: 'name', value: 'here' }])).toBe('WrongClock')
    expect((await act(page, 'unsent')).counters).toEqual([])
    await page.evaluate(() => void (Date.now = (window as unknown as { rightNow: () => number }).rightNow))
    expect(await act(page, 'readAgain')).toMatchObject([{ value: 'one' }])
  })
})

test('changes too long for one entry are parted, but those of one record', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'start')
    const long = 'é'.repeat(75_000)
    const gesture = [{ record: 'channel_meta/S/three', field: 'logo_url', value: 'x' }, ...['one', 'two', 'three'].map((key) => ({ record: `channel_meta/S/${key}`, field: 'name', value: long }))]
    expect(await act(page, 'gesture', gesture)).toBe('kept')
    expect((await act(page, 'unsent')).counters).toEqual([1, 2])
    expect(await act(page, 'recordsWaiting')).toEqual([['three', 'three', 'one'], ['two']])
  })
})
