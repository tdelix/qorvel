import { expect, test } from 'vitest'
import { recordsOfEntries, written } from './changes.ts'
import { parseIdentifier } from './crypto/identifier.ts'
import { namingFiles } from './naming-files.ts'
import { emptyOverlay } from './shared/shared.mjs'

const [first, second, there] = ['a1', 'a2', 'a3'].map((pair) => parseIdentifier(pair.repeat(16))!) as [never, never, never]

test('what is told again in one entry names every file that waits, and none that the storage has', () => {
  const fields = [first, second, there].map((value, index) => ({ record: `source_file/${index}`, field: 'attachment_id', value }))
  const said = recordsOfEntries(written([{ record: 'source/0', field: 'name', value: first }, ...fields], () => '000000000000001:0000000000:a', emptyOverlay()))
  expect(said).toHaveLength(1)
  expect(namingFiles([{ counter: 1 }], said, [first, second])).toEqual([{ counter: 1, files: [first, second] }])
})

test('each entry names its own file, and one that has none says nothing of files', () => {
  const said = [[{ record: 'source_file/a', field: 'attachment_id', value: first }], [{ record: 'source/b', field: 'name', value: second }], [{ record: 'favorites/P', element: first, tag: 't' }]]
  expect(namingFiles([{ counter: 1 }, { counter: 2 }, { counter: 3 }], said, [first, second])).toEqual([{ counter: 1, files: [first] }, { counter: 2 }, { counter: 3 }])
})
