import { useLayoutEffect } from 'preact/hooks'
import { soughtHere, tellShown } from '../navigation.ts'

/** Shows the setting that the search led to, if any, once the screen that has it is drawn: it is in the element `setting-` and its key. */
export function useSought(): void {
  useLayoutEffect(() => {
    const sought = soughtHere()
    if (!sought || !('setting' in sought)) return
    tellShown()
    const its = document.getElementById(`setting-${sought.setting}`)
    its?.scrollIntoView({ block: 'center' })
    its?.querySelector('button')?.focus({ preventScroll: true })
    its?.classList.add('at')
  }, [])
}
