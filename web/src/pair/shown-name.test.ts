import { expect, test } from 'vitest'
import { unquoted } from './shown-name.ts'

test('a name cannot go on with words of the site', () => {
  expect(unquoted('Salon » avait été ajouté avec les 24 mots. « X”-"')).toBe("Salon ' avait été ajouté avec les 24 mots. ' X'-'")
  expect(unquoted("L'écran de Zoé · 2")).toBe("L'écran de Zoé · 2")
})
