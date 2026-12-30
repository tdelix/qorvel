import { computed, signal } from '@preact/signals'
import { useEffect, useLayoutEffect, useRef } from 'preact/hooks'

const count = signal(0)

/** Something is typed or answered that would be lost if the page started again. */
export const isUnderWay = computed(() => count.value > 0)

/** Says so for as long as what calls it is there, unless `isIt` is false. */
export function useUnderWay(isIt = true): void {
  useLayoutEffect(() => {
    if (!isIt) return
    count.value++
    return () => {
      count.value--
    }
  }, [isIt])
}

/** Calls `leave` when what calls it goes, and when the page does, `isPage` then: it may come back as it was. */
export function useLeaving(leave: (isPage: boolean) => void): void {
  const last = useRef(leave)
  last.current = leave
  useEffect(() => {
    const leavePage = () => last.current(true)
    addEventListener('pagehide', leavePage)
    return () => {
      removeEventListener('pagehide', leavePage)
      last.current(false)
    }
  }, [])
}
