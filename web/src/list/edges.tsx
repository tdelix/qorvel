import type { ComponentChildren } from 'preact'
import { useLayoutEffect, useRef } from 'preact/hooks'

/** What stays in sight while the list goes by. A heading that is gone to stops under it, and so does what takes the focus. */
export const Top = ({ isHidden = false, children }: { isHidden?: boolean; children: ComponentChildren }) => (
  <Edge name="top" isHidden={isHidden}>
    {children}
  </Edge>
)
/** The same under the list. */
export const Foot = ({ children }: { children: ComponentChildren }) => <Edge name="bottom">{children}</Edge>

function Edge({ name, isHidden = false, children }: { name: 'top' | 'bottom'; isHidden?: boolean; children: ComponentChildren }) {
  const keeps = `scroll-padding-${name}`
  const area = useRef<HTMLDivElement>(null)
  const fit = () => void area.current?.closest('main')?.style.setProperty(keeps, `${area.current.offsetHeight}px`)
  // Each time what is in it changes, before anything that is drawn with it is brought into sight.
  useLayoutEffect(fit)
  useLayoutEffect(() => {
    const main = area.current?.closest('main')
    if (!main) return
    const resized = new ResizeObserver(fit)
    resized.observe(area.current!)
    return () => {
      resized.disconnect()
      main.style.removeProperty(keeps)
    }
  }, [])
  return (
    <div ref={area} class={name === 'top' ? 'list-head' : 'list-foot'} hidden={isHidden}>
      {children}
    </div>
  )
}
