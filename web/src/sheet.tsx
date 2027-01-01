import type { ComponentChildren } from 'preact'
import { useId, useLayoutEffect, useRef } from 'preact/hooks'
import { text } from './language.ts'

/**
 * Something to choose or to answer, over the page, which waits: Escape, a touch beside it and its last button, `leave`, all leave it as it was; with `onLeave`, that button is an answer of its own,
 * and with `isKept` a touch beside does nothing: what was typed is too long to be lost by one.
 * The browser keeps the focus inside, and
 * gives it back to what opened it. It starts on the first button, or on `leave` when `isCareful`: the others give away what cannot be taken back.
 */
export function Sheet({ title, close, leave = text('ask_cancel'), isCareful = false, isKept = false, onLeave = close, children }: { title: string; close(): void; leave?: string; onLeave?(): void; isCareful?: boolean; isKept?: boolean; children: ComponentChildren }) {
  // There may be one over another.
  const id = useId()
  const dialog = useRef<HTMLDialogElement>(null)
  useLayoutEffect(() => {
    const opened = dialog.current!
    opened.showModal()
    return () => opened.close()
  }, [])
  // The second click of the two that opened it is not one beside it.
  // Escape says so at once by `cancel`. `close` is told later: what opens this again meanwhile would be undone by it. The page may also put another one in its place, which is not to be closed
  // by the end of this one.
  return (
    <dialog ref={dialog} class="sheet" aria-labelledby={id} onCancel={() => close()} onClose={() => dialog.current && close()} onClick={({ target, detail }) => target === dialog.current && !isKept && detail < 2 && close()}>
      <div>
        <h2 id={id} class="question">
          {title}
        </h2>
        {children}
        <button type="button" class="secondary" autofocus={isCareful} onClick={onLeave}>
          {leave}
        </button>
      </div>
    </dialog>
  )
}
