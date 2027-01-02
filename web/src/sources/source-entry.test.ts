// What is typed is read as the app reads it: both answer to spec/sync/source-entry-v1.json. Fictive hosts and accounts only.
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect, test } from 'vitest'
import { readAccess, type Access } from '../shared/shared.mjs'
import { changedAccess, InvalidEntry, resolveEntry, xtreamLink, type EntryProblem, type SourceEntry } from './source-entry.ts'

type Kept = { type: string; address: string; secrets: Record<string, string> }
type Case = { name: string; entry: SourceEntry; opens?: Kept; account?: Kept; refused?: EntryProblem; tries?: string[] }

const { cases } = JSON.parse(readFileSync(join(import.meta.dirname, '../../../spec/sync/source-entry-v1.json'), 'utf8')) as { cases: Case[] }
const [host, user, password] = ['fictive.example', 'fictiveuser', 'fictivepass']
const xtream = (server: string, username = user, typed = password): SourceEntry => ({ type: 'XTREAM', server, username, password: typed })

const kept = ({ type, scheme, host, basePath, secrets }: Access): Kept => ({
  type,
  address: `${scheme}://${host}${basePath}`,
  secrets: Object.fromEntries(secrets.map(({ name, value }) => [name, value])),
})

test.each(cases)('$name', ({ entry, opens, account, refused }) => {
  if (opens) expect(kept(resolveEntry(entry).access)).toEqual(opens)
  else {
    // Without an address told by the case, a device would look for the portal, and this page may not.
    expect(() => resolveEntry(entry)).toThrow(new InvalidEntry(refused ?? 'portal'))
  }
  if (entry.type !== 'M3U') return
  const link = xtreamLink(entry.url)
  expect(link && kept(resolveEntry({ type: 'XTREAM', ...link }).access)).toEqual(account ?? null)
})

test('a refusal tells its kind and nothing of what was typed', () => {
  const refused = cases.filter(({ opens }) => !opens)
  expect(new Set(refused.map((one) => one.refused ?? 'portal'))).toEqual(new Set(['missing', 'address', 'portal', 'mac', 'credential']))
  for (const { entry } of refused) {
    try {
      resolveEntry(entry)
    } catch (error) {
      for (const typed of [host, 'portal.example', user, password]) expect(`${error} ${(error as Error).stack?.split('\n')[0]}`).not.toContain(typed)
    }
  }
})

test('what is no address at all is no link', () => {
  for (const other of ['', 'not an address at all', 'file:///get.php?username=a&password=b']) expect(xtreamLink(other), other).toBeNull()
})

test('the name typed is kept, cut to what the app takes, and the host stands for none, without its port', () => {
  expect(resolveEntry(xtream(`http://${host}:8080`)).name).toBe(host)
  expect(resolveEntry(xtream(`http://${host}`), '  Living room ').name).toBe('Living room')
  expect(resolveEntry(xtream(`http://${host}`), 'x'.repeat(200)).name).toHaveLength(100)
  // Never through the middle of a character.
  expect(resolveEntry(xtream(`http://${host}`), 'x'.repeat(99) + '📺').name).toBe('x'.repeat(99))
})

test('what is kept reads back as every device reads it', () => {
  const { access } = resolveEntry(xtream(`https://${host}/tv`, 'a/b', 'p%c'))
  expect(readAccess(access.text)?.secrets.map(({ name, value }) => [name, value])).toEqual([['username', 'a/b'], ['password', 'p%c']])
})

test('what is left empty over a source stays as it was, whatever else is typed', () => {
  const { access: held } = resolveEntry(xtream(`https://${host}/tv`))
  const edit = (server: string, username = '', typed = '') => kept(changedAccess(held, xtream(server, username, typed)))
  const was = kept(held)
  expect(edit(`https://${host}/tv`)).toEqual(was)
  expect(edit('')).toEqual(was)
  expect(edit(' ', ' other ')).toEqual({ ...was, secrets: { username: 'other', password } })
  expect(edit('http://autre.example:8080')).toEqual({ ...was, address: 'http://autre.example:8080' })
  expect(edit('http://autre.example/get.php?username=u&password=p')).toEqual({ type: 'XTREAM', address: 'http://autre.example', secrets: { username: 'u', password: 'p' } })

  const list = resolveEntry({ type: 'M3U', url: `http://${host}/a.m3u` }).access
  expect(kept(changedAccess(list, { type: 'M3U', url: '' }))).toEqual(kept(list))
  expect(kept(changedAccess(list, { type: 'M3U', url: `http://${host}/b.m3u` })).secrets).toEqual({ list_url: `http://${host}/b.m3u` })

  const portal = resolveEntry({ type: 'STALKER', portal: 'http://portail.example/c/', mac: '001A79000000', serialNumber: '12' }).access
  // Shown as it is kept, which is not what was typed.
  expect(kept(changedAccess(portal, { type: 'STALKER', portal: 'http://portail.example/portal.php', mac: '', serialNumber: '' }))).toEqual(kept(portal))
  expect(kept(changedAccess(portal, { type: 'STALKER', portal: '', mac: '00-1a-79-00-00-01', serialNumber: '' })).secrets).toEqual({ mac: '00:1A:79:00:00:01', serial_number: '12' })
})

test('the serial number goes when it is asked to, whatever is typed', () => {
  const portal = resolveEntry({ type: 'STALKER', portal: 'http://portail.example/c/', mac: '001A79000000', serialNumber: '12' }).access
  for (const serialNumber of ['', '34']) expect(kept(changedAccess(portal, { type: 'STALKER', portal: '', mac: '', serialNumber }, true)).secrets).toEqual({ mac: '00:1A:79:00:00:00', serial_number: '' })
})

test('what is typed over a source is checked as what is typed for a new one', () => {
  const { access: held } = resolveEntry(xtream(`https://${host}/tv`))
  const refusal = (from: Access, entry: SourceEntry) => {
    try {
      changedAccess(from, entry)
      return null
    } catch (error) {
      return (error as InvalidEntry).why
    }
  }
  expect(refusal(held, xtream('not an address', '', ''))).toBe('address')
  // Its path is shown, and is that of the address that stays.
  expect(refusal(held, xtream('', 'tv', ''))).toBe('credential')
  expect(refusal(held, { type: 'M3U', url: `http://${host}/a.m3u` })).toBe('address')
  const portal = resolveEntry({ type: 'STALKER', portal: 'http://portail.example/c/', mac: '001A79000000', serialNumber: '' }).access
  expect(refusal(portal, { type: 'STALKER', portal: '', mac: '00:1A', serialNumber: '' })).toBe('mac')
  expect(refusal(portal, { type: 'STALKER', portal: 'autre.example', mac: '', serialNumber: '' })).toBe('portal')
})
