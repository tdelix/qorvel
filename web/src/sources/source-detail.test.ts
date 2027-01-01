import { expect, test } from 'vitest'
import { hostOf } from './source-detail.ts'

test('nothing of an address is shown but its host, and nothing of one that is not plain', () => {
  const shown = (host: string | null) => hostOf({ host: host as string })
  expect(shown('Panel.example:8080')).toBe('Panel.example')
  expect(shown('[2001:db8::1]:80')).toBe('[2001:db8::1]')
  for (const other of [null, '', 'user:pass@panel.example', 'panel.example/account', 'panel.example?u=a', ':80']) expect(shown(other)).toBe('')
})
