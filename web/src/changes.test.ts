import { expect, test } from 'vitest'
import { recordsOfEntries, written, type Change } from './changes.ts'
import { emptyOverlay } from './shared/shared.mjs'

const field = (record: string, name: string, value: string | number = 1): Change => ({ record, field: name, value })
const clocksOf = (changes: Change[]) => {
  let last = 0
  const said = written(changes, () => `000000000000001:${String(++last).padStart(10, '0')}:aa`, emptyOverlay())
  return [...said.fields.map(({ clock }) => clock), ...said.entries.map(({ tag }) => tag)].map((clock) => Number(clock.split(':')[1]))
}

test('the fields of a record that follow each other are of one time, and what comes after is of later', () => {
  expect(clocksOf([field('source_file/a', 'attachment_id', 'aa'), field('source_file/a', 'attachment_size'), field('source/a', 'name', 'A')])).toEqual([1, 1, 2])
  // The last one wins.
  expect(clocksOf([field('source/a', 'name', 'A'), field('source/a', 'name', 'B'), field('source/a', 'created_at')])).toEqual([1, 2, 2])
})

test('the fields of a file are never parted, whatever else is to be told', () => {
  const file = ['attachment_id', 'attachment_key', 'attachment_sha256'].map((name) => field('source_file/a', name, 'x'.repeat(50_000)))
  const names = Array.from({ length: 5 }, (_, at) => field(`source/${at}`, 'name', 'x'.repeat(60_000)))
  let last = 0
  const entries = recordsOfEntries(written([...names, ...file], () => `000000000000001:${String(++last).padStart(10, '0')}:aa`, emptyOverlay())) as { record: string }[][]
  expect(entries).toHaveLength(2)
  expect(entries.filter((entry) => entry.some(({ record }) => record === 'source_file/a'))).toHaveLength(1)
})
