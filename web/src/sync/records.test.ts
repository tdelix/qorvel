import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect, test } from 'vitest'
import { signedJson } from '../crypto/signed-json.ts'
import { emptyOverlay, readAccess } from '../shared/shared.mjs'
import { readRecords } from './records.ts'

type Case = {
  name: string
  records: string
  fields: { record: string; field: string; value: string | number | null; clock: string }[]
  entries: { record: string; element: string; tag: string; removedAt: number | null }[]
}
const { version, cases } = JSON.parse(readFileSync(join(import.meta.dirname, '../../../spec/sync/records-v1.json'), 'utf8')) as { version: number; cases: Case[] }

test('the version is the one this module reads, and the file is not empty', () => expect([version, cases.length > 50]).toEqual([1, true]))

test.each(cases)('$name', ({ records, fields, entries }) => {
  const signed = signedJson(new TextEncoder().encode(`{"records":${records}}`))
  const read = readRecords(signed['records'] as unknown[])
  // `toEqual` tells 0 from -0.
  expect(read.fields.map(({ record, field, value, clock }) => ({ record, field, value, clock }))).toEqual(fields)
  expect(read.entries.map(({ record, element, tag, removedAt }) => ({ record, element, tag, removedAt }))).toEqual(entries)
  expect(() => emptyOverlay().mergedWith(read.fields, read.entries)).not.toThrow()
})

test('a backup says in one value what opens its source', () => {
  const { backup } = JSON.parse(readFileSync(join(import.meta.dirname, '../../../spec/crypto/vectors-v1.json'), 'utf8')) as { backup: { state: unknown[] }[] }
  const fields = backup.flatMap(({ state }) => readRecords(signedJson(new TextEncoder().encode(JSON.stringify({ state })))['state'] as unknown[]).fields)
  const accesses = fields.filter(({ field }) => field === 'access').map(({ value }) => readAccess(value))
  expect(accesses.length).toBeGreaterThan(0)
  for (const access of accesses) expect(access?.host).toBeTruthy()
  expect(fields.filter(({ field }) => ['host', 'username', 'password'].includes(field))).toEqual([])
})
