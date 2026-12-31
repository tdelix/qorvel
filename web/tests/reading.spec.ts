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
  withBuiltPage(page, 'tests/journal', async (address) => {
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

test('a setting of a device alone is left out, and one that this version does not know is kept', async ({ page }) => {
  await withPage(page, async () => {
    const said = [{ ...name(1, 'low'), record: 'setting/render_level', field: 'value' }, { ...name(1, 'x'), record: 'setting/P/later', field: 'value' }, name(1, 'kept')]
    expect((await act(page, 'read', [[1, said]])).fields.map(({ value }) => value).sort()).toEqual(['kept', 'x'])
    expect(await act(page, 'gesture', [{ record: 'setting/render_level', field: 'value', value: 'low' }])).toBe('RangeError')
  })
})

test('what another device wrote on a branch that lost stays', async ({ page }) => {
  await withPage(page, async () => {
    // Its entry is sealed for a key that nobody of the household has any more.
    expect(await act(page, 'readOnLostBranch')).toEqual({
      warnings: ['refusedEntry'],
      names: ['here', 'theirs'],
      // So is the snapshot that this browser had published there, which leaves its place at once to one that everybody reads.
      hadSnapshot: true,
      snapshot: { by: 'here', epoch: 2, covers: '1', covered: { here: { max: 1, gaps: [] }, phone: { max: 1, gaps: [] } }, isStateWhole: true, isForPhone: false },
    })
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

test('what waits for a key that never comes is said for 30 days, and is read all the same if it comes', async ({ page }) => {
  await withPage(page, async () => {
    const entry = await act(page, 'laterFor', 'entry', [0, 20, 29, 31, 32])
    expect(entry.map(({ warnings }) => warnings.includes('laterKey'))).toEqual([true, true, true, false, false])
    expect(entry.at(-1)).toMatchObject({ names: [] })
    expect(await act(page, 'laterComes')).toMatchObject({ warnings: [], names: ['later'] })

    // This browser has all that there is but that: one of its own takes the place of the one that nobody reads.
    expect((await act(page, 'laterFor', 'snapshot', [0, 29, 31, 32])).map(({ warnings, isOwn }) => [...warnings, isOwn])).toEqual([['laterKey', false], ['laterKey', false], [true], [true]])
    // Something else is missing: it leaves it there.
    const snapshot = await act(page, 'laterFor', 'snapshot', [0, 29, 31, 32], false)
    expect(snapshot.map(({ warnings }) => warnings.filter((warning) => warning !== 'missingEntry'))).toEqual([['laterKey'], ['laterKey'], ['refusedSnapshot'], ['refusedSnapshot']])
    expect(snapshot.every(({ downloads }) => downloads === 0)).toBe(true)
    expect(await act(page, 'laterComes')).toMatchObject({ warnings: [], names: ['later'], downloads: 1 })
  })
})

test('what waits is forgotten when the journal is to be read from its start', async ({ page }) => {
  await withPage(page, async () => {
    for (const by of ['cursor', 'branch'] as const) {
      expect(await act(page, 'laterForgotten', by), by).toEqual({ before: { epoch: 3, position: null, since: expect.any(Number) }, asked: 'null', now: null })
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
    await act(page, 'gesture', [{ ...favourite, isIn: true }])
    expect((await act(page, 'inState')).entries.filter(({ removedAt }) => removedAt === null), 'one taken out may come back').toHaveLength(1)
  })
})

test('what is of a vault that was left is not written in the next one', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'writtenForAnother')).toEqual(['Error', 'Error', 0, 'ready', 'kept', 1])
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

test('what was written under a clock that is ahead is sent once it is right, and as of then', async ({ page }) => {
  const [minute, day] = [60_000, 86_400_000]
  await withPage(page, async () => {
    const right = { wrong: 'WrongClock', sentWhileWrong: 0, names: ['third'], standing: 0, areApart: true, isAsSent: true }
    const late = await act(page, 'writtenAhead', day)
    expect(late).toMatchObject(right)
    expect(late.latest).toBeLessThan(minute)
    expect(late.next).toBeLessThan(minute)
    // What it was written over wins otherwise.
    const after = await act(page, 'writtenAhead', day, 2 * day)
    expect(after).toMatchObject(right)
    expect(after.earliest).toBeGreaterThanOrEqual(2 * day)
    expect(after.latest).toBeLessThan(2 * day + minute)
    const between = await act(page, 'writtenAhead', 3 * day, 2 * day)
    expect(between).toMatchObject(right)
    expect(between.earliest).toBeGreaterThanOrEqual(2 * day)
    expect(between.latest).toBeLessThan(2 * day + minute)
    // Within what a device may write, it stays as it was.
    const near = await act(page, 'writtenAhead', 4 * minute)
    expect(near).toMatchObject({ ...right, wrong: 'done', sentWhileWrong: 2 })
    expect(near.latest).toBeGreaterThanOrEqual(4 * minute)
  })
})

test('what may have been sent is sent again as it was, even of later than now', async ({ page }) => {
  await withPage(page, async () => {
    const { asked, name, isAsSent } = await act(page, 'sentAgain')
    expect(asked.map(({ length }) => length)).toEqual([20, 20, 10])
    expect(asked[1]).toEqual(asked[0])
    expect([name, isAsSent]).toEqual(['27', true])
  })
})

test('a device that lost the time reads what the others wrote, and writes nothing until it has it back', async ({ page }) => {
  await withPage(page, async () => {
    await page.evaluate(() => void Object.assign(window, { rightNow: Date.now, was: (Date.now = () => 1000) }))
    expect(await act(page, 'read', [[1, [name(1, 'one')]]])).toMatchObject({ fields: [{ value: 'one' }] })
    expect(await act(page, 'gesture', [{ record: 'channel_meta/S/one', field: 'name', value: 'here' }])).toBe('WrongClock')
    expect((await act(page, 'unsent')).counters).toEqual([])
    await page.evaluate(() => void (Date.now = (window as unknown as { rightNow: () => number }).rightNow))
    expect(await act(page, 'gesture', [{ record: 'channel_meta/S/one', field: 'name', value: 'here' }])).toBe('kept')
    expect((await act(page, 'inState')).fields).toMatchObject([{ value: 'here' }])
  })
})

test('a reading under a clock that is ahead does not take its time', async ({ page }) => {
  await withPage(page, async () => {
    await page.evaluate(() => void Object.assign(window, { rightNow: Date.now, was: (Date.now = () => 4_000_000_000_000) }))
    await act(page, 'read', [[1, [name(1, 'one')]]])
    await page.evaluate(() => void (Date.now = (window as unknown as { rightNow: () => number }).rightNow))
    await act(page, 'gesture', [{ record: 'channel_meta/S/two', field: 'name', value: 'here' }])
    const { fields } = await act(page, 'inState')
    expect(fields.map(({ clock }) => Number(clock.split(':')[0])).sort().at(-1)).toBeLessThan(3_000_000_000_000)
  })
})

test('changes too long for one entry are parted, but those of one source', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'start')
    const long = 'é'.repeat(75_000)
    const namesOf = (record: string, fields: string[]) => fields.map((field) => ({ record, field, value: long }))
    const channel = [...namesOf('channel_meta/S/one', ['name', 'logo_url']), ...namesOf('channel_meta/S/two', ['name'])]
    expect(await act(page, 'gesture', [...channel, ...namesOf('source/three', ['name', 'epg_url'])])).toBe('kept')
    expect(await act(page, 'recordsWaiting')).toEqual([['one', 'one'], ['two'], ['three', 'three']])
  })
})

test('thousands of channels hidden at once are one gesture in several entries, and shown again in one', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'start')
    const channels = (isIn: boolean) => Array.from({ length: 5000 }, (_, at) => ({ record: 'hidden/P', element: `channel/8d0c5f0e-3b7a-4c55-9a43-1f6f5b0f6a11/some-channel-${at}`, isIn }))
    expect(await act(page, 'gesture', channels(true))).toBe('kept')
    const { counters, records } = await act(page, 'unsent')
    expect(counters.length).toBeGreaterThan(1)
    expect(records).toHaveLength(5000)
    expect(await act(page, 'gesture', channels(false))).toBe('kept')
    const { entries } = await act(page, 'inState')
    expect(entries).toHaveLength(5000)
    expect(entries.filter(({ removedAt }) => removedAt === null)).toEqual([])
  })
})

test('each addition of a gesture has a tag of its own, and the changes of a gesture are made one after the other', async ({ page }) => {
  await withPage(page, async () => {
    await act(page, 'start')
    const [one, two] = ['one', 'two'].map((source) => ({ record: 'favorites/P', element: `channel/${source}/news` }))
    const name = { record: 'channel_meta/S/one', field: 'name' }
    expect(await act(page, 'gesture', [{ ...one!, isIn: true }, { ...two!, isIn: true }, { ...two!, isIn: false }, { ...name, value: 'first' }, { ...name, value: 'a last' }])).toBe('kept')
    const { fields, entries } = await act(page, 'inState')
    expect(new Set(entries.map(({ tag }) => tag)).size).toBe(2)
    expect(entries.map(({ element, removedAt }) => [element, removedAt !== null]).sort()).toEqual([[one!.element, false], [two!.element, true]])
    expect(fields).toMatchObject([{ value: 'a last' }])
    // The next gesture goes on from the last of them, even within the same millisecond.
    await page.evaluate(() => {
      const now = Date.now()
      Date.now = () => now
    })
    await act(page, 'gesture', [{ ...name, value: 'second' }, { ...name, value: 'third' }])
    await act(page, 'gesture', [{ ...name, value: 'fourth' }])
    expect((await act(page, 'inState')).fields).toMatchObject([{ value: 'fourth' }])
  })
})

test('a group that another device deleted meanwhile does not come back by a name, and one deleted here does', async ({ page }) => {
  await withPage(page, async () => {
    expect(await act(page, 'groupGesture', 'rename', null)).toEqual({ isMade: true, isUndone: true, name: 'Mine', written: 3 })
    expect(await act(page, 'groupGesture', 'rename', 'gesture'), 'renamed too late').toEqual({ isMade: false, isUndone: false, name: null, written: 1 })
    expect(await act(page, 'groupGesture', 'rename', 'undo'), 'taken back too late').toEqual({ isMade: true, isUndone: false, name: null, written: 2 })
    expect(await act(page, 'groupGesture', 'delete', null)).toEqual({ isMade: true, isUndone: true, name: 'Mine', written: 3 })
  })
})
