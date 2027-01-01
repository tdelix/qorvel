import { forgetChoice, readChoice, saveChoice } from '../saved.ts'

// The wrong tries of a PIN in a row, kept by this browser: another visit does not start them again. Whoever clears what it keeps does.
// They are counted for the one profile that is asked for, `of`, as in the app; where the PIN of several would do, null, together.

/** `until` is when the next one is looked at, null when it is at once; `at` when the last wrong one was given, null when nobody kept it. */
type Tries = { wrong: number; until: number | null; at: number | null }

/** The wrong try that costs the first wait, as in the app. */
const firstWaitAt = 5
const minute = 60_000
const longestWait = 60 * minute
/** Without a wrong one for so long, those before it are forgotten: where the PIN of a child alone is given, no right one makes up for them. */
const lasting = 24 * 60 * minute

/** The wait after so many wrong tries in a row: one minute, then twice the one before. */
export const waitAfter = (wrong: number): number => (wrong < firstWaitAt ? 0 : Math.min(minute * 2 ** Math.min(wrong - firstWaitAt, 10), longestWait))

type Of = string | null
const nameOf = (of: Of) => (of === null ? 'pin' : `pin.${of}`)
const none: Tries = { wrong: 0, until: null, at: null }
/** For a browser that keeps nothing. */
const inMemory = new Map<Of, Tries>()
/** When the last one that this page counted was given, and the wrong one before it. */
const counted = new Map<Of, { at: number; former: number | null }>()

function read(of: Of): Tries {
  try {
    const { wrong, until, at } = JSON.parse(readChoice(nameOf(of)) ?? '') as Record<string, unknown>
    if (Number.isSafeInteger(wrong) && (wrong as number) >= 0 && (until === null || Number.isFinite(until))) return { wrong, until, at: Number.isFinite(at) ? at : null } as Tries
  } catch {
    // Nothing is kept, or not by this site.
  }
  return inMemory.get(of) ?? none
}

function keep(of: Of, tries: Tries): void {
  inMemory.set(of, tries)
  saveChoice(nameOf(of), JSON.stringify(tries))
}

/** Those that still count. Of one that is said to be to come, as the clock was set back, or whose time is not known, the day starts now. */
function current(of: Of, now: number): Tries {
  const tries = read(of)
  if (tries.wrong === 0) return tries
  if (tries.at === null || tries.at > now) keep(of, { ...tries, at: now })
  else if (now - tries.at >= lasting) forgetTries(of)
  return read(of)
}

/** How long no try is looked at, 0 when the next one is. More than the whole wait means that the clock was set back: the wait starts again. */
export function waitLeft(now: number, of: Of = null): number {
  const { wrong, until, at } = current(of, now)
  if (until === null) return 0
  const whole = waitAfter(wrong)
  if (until - now > whole) keep(of, { wrong, until: now + whole, at })
  return Math.max(0, Math.min(until - now, whole))
}

/** Counts a try as wrong before it is looked at: leaving the page meanwhile gives no free one. Gives the wait that it costs. */
export function countTry(now: number, of: Of = null): number {
  const { wrong: before, at: former } = current(of, now)
  const wrong = before + 1
  const wait = waitAfter(wrong)
  counted.set(of, { at: now, former })
  keep(of, { wrong, until: wait > 0 ? now + wait : null, at: now })
  return wait
}

/** The last one counted was right, but says nothing of those before it: they still count, for as long as they would have. */
export function takeTryBack(of: Of = null): void {
  const { wrong, at } = read(of)
  keep(of, { wrong: Math.max(0, wrong - 1), until: null, at: counted.get(of)?.at === at ? counted.get(of)!.former : at })
}

export function forgetTries(of: Of = null): void {
  inMemory.delete(of)
  forgetChoice(nameOf(of))
}
