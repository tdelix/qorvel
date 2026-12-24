import type { ComponentChildren } from 'preact'
import { useLayoutEffect, useRef } from 'preact/hooks'
import { text } from './language.ts'

/**
 * Something to choose or to answer, over the page, which waits: Escape, a touch beside it and its last button all leave it as it was. The browser keeps the focus inside, and
 * gives it back to what opened it.
 */
export function Sheet({ title, close, children }: { title: string; close(): void; children: ComponentChildren }) {
  const dialog = useRef<HTMLDialogElement>(null)
  useLayoutEffect(() => {
    const opened = dialog.current!
    opened.showModal()
    return () => opened.close()
  }, [])
  // The page may put another one in its place, which is not to be closed by the end of this one, told later.
  return (
    <dialog ref={dialog} class="sheet" aria-labelledby="sheet-title" onClose={() => dialog.current && close()} onClick={({ target }) => target === dialog.current && close()}>
      <div>
        <h2 id="sheet-title" class="question">
          {title}
        </h2>
        {children}
        <button type="button" class="secondary" onClick={close}>
          {text('ask_cancel')}
        </button>
      </div>
    </dialog>
  )
}
