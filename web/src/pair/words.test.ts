// @vitest-environment happy-dom
import { beforeAll, expect, test } from 'vitest'
import { openLanguage, text } from '../language.ts'
import { told } from './words.tsx'

beforeAll(openLanguage)

test('what is to be done differs, and so does what is said: update, type the new words, or neither', () => {
  expect(told({ kind: 'newerFormat' })).toBe(text('site_words_newer'))
  expect(told({ kind: 'formerWords' })).toBe(text('vault_storage_former_words'))
  expect(told({ kind: 'notTheVault' })).toBe(text('vault_storage_not_the_vault'))
})
