import { expect, test } from 'vitest'
import { mostStateBytes, sealSnapshot } from '../crypto/snapshot.ts'
import { recordsOfEntry } from '../changes.ts'
import { FieldWrite } from '../shared/shared.mjs'
import { sizeOf } from './state-size.ts'

const mebibyte = 1_048_576
const heavy = (count: number, value = 'x'.repeat(mebibyte)) => ({ writes: Array.from({ length: count }, (_, at) => new FieldWrite(`channel_meta/s/${at}`, 'name', value, '000000000000001:0000000000:d')), additions: [] })

test('a vault says that it is nearly too large, then that no snapshot can hold it', async () => {
  expect(sizeOf(heavy(0))).toBeNull()
  expect(sizeOf(heavy(23))).toBeNull()
  expect(sizeOf(heavy(25))).toBe('nearly')
  const over = heavy(mostStateBytes / mebibyte)
  expect(sizeOf(over)).toBe('tooLarge')
  await expect(sealSnapshot({} as never, '' as never, {} as never, new Map(), recordsOfEntry({ fields: over.writes, entries: [] }))).rejects.toMatchObject({ check: 'tooLarge' })
})

test('what takes several bytes is counted for what it takes', () => {
  expect(sizeOf(heavy(13, 'é'.repeat(mebibyte)))).toBe('nearly')
  expect(sizeOf(heavy(13))).toBeNull()
})
