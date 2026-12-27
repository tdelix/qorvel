import { computed, signal } from '@preact/signals'
import { useLayoutEffect } from 'preact/hooks'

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
