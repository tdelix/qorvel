import { useEffect, useState } from 'preact/hooks'
import { ToldLast, type Told } from '../list/told.tsx'
import type { Screen } from '../navigation.ts'

/** What the screen that opens next is to tell of what the last one did. */
let next: { on: Screen; words(): string } | null = null
export const tellOn = (on: Screen, words: () => string): void => void (next = { on, words })

/** What there is to tell on the screen `to`, once. */
export function takeTold(to: Screen): Told | null {
  const its = next?.on === to ? { words: next.words, undo: null } : null
  next = null
  return its
}

/** At the foot of the screen `to`: once it is drawn, for it to be read aloud. */
export function ToldHere({ to }: { to: Screen }) {
  const [told, setTold] = useState<Told | null>(null)
  useEffect(() => {
    setTold(takeTold(to))
  }, [])
  return <ToldLast told={told} takeBack={() => {}} forget={() => setTold(null)} />
}
