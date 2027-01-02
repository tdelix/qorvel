import { expect, test } from 'vitest'
import { emptyOverlay, FieldWrite } from './shared/shared.mjs'
import { filesLeftOut } from './unneeded-files.ts'

const clock = '000000000000010:0000000000:a'
const names = (record: string, file: string) => new FieldWrite(record, 'attachment_id', file, clock)
const [list, index, shared] = ['a1', 'b2', 'c3'].map((pair) => pair.repeat(16)) as [string, string, string]

test('the files of a source that is gone are left out, but for one that another source names, or that is not of a source', () => {
  const others = [names('source_file/kept', shared), names('something/else', 'd4'.repeat(16))]
  const before = emptyOverlay().mergedWith([names('source_file/gone', list), names('source_index/gone', index), names('source_index/also', shared), ...others], [])
  expect(filesLeftOut(before, emptyOverlay().mergedWith(others, [])).sort()).toEqual([list, index])
  expect(filesLeftOut(before, before)).toEqual([])
})
