import { globSync, readFileSync } from 'node:fs'
import { expect, test } from 'vitest'

/** What writes in the vault for whoever asks: each file that takes one of them, by where it takes it from. */
const takers = (name: string) =>
  globSync('src/**/*.{ts,tsx}')
    .filter((file) => !file.includes('.test.') && new RegExp(`import (?:type )?\\{[^}]*\\b${name}\\b[^}]*\\}`).test(readFileSync(file, 'utf8')))
    .map((file) => [file, new RegExp(`import (?:type )?\\{[^}]*\\b${name}\\b[^}]*\\} from '([^']+)'`).exec(readFileSync(file, 'utf8'))![1]!])

test('no screen writes in the vault but by the lock, which asks for the PIN', () => {
  for (const name of ['writeGesture', 'writeChanges', 'checkWriting']) {
    const found = takers(name)
    expect(found.length, name).toBeGreaterThan(0)
    expect(found.filter(([, from]) => !from!.endsWith('profiles/lock.ts') && from !== './lock.ts'), name).toEqual([])
  }
  // The whole journal under a name would give them all.
  const whole = globSync('src/**/*.{ts,tsx}').filter((file) => !file.includes('.test.') && /(?:import[^'"{]*\*[^'"]*|export[^'"]*from |import\()['"][^'"]*\/journal-store\.ts['"]/.test(readFileSync(file, 'utf8')))
  expect(whole).toEqual(['src/profiles/lock.ts'])
  // Those that do something else than write a change ask first by themselves.
  for (const [name, asks] of [['revoke', 'allowedIfMissing'], ['keepGuests', 'allowedIfMissing'], ['importBackup', 'allowedIfMissing'], ['prepareNewCode', 'passOfAdult']] as const) {
    const found = takers(name)
    expect(found.length, name).toBeGreaterThan(0)
    for (const [file] of found) expect(readFileSync(file!, 'utf8'), `${file} asks before ${name}`).toMatch(new RegExp(`await ${asks}\\(`))
  }
})

test('the words give a PIN from the place that asks for them alone', () => {
  for (const name of ['givePinByWords', 'tryWords']) expect(takers(name).map(([file]) => file), name).toEqual(['src/profiles/forgotten-sheet.tsx'])
})
