import { checks } from './checks.ts'

/** Plays every check, in order, and gives what failed. */
async function play(): Promise<string[]> {
  const failures: string[] = []
  for (const [name, check] of Object.entries(checks)) {
    try {
      await check()
    } catch (error) {
      failures.push(`${name}: ${error}`)
    }
  }
  return failures
}

Object.assign(window, { play, count: Object.keys(checks).length })
