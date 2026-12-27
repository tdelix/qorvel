import type { RefObject } from 'preact'

/** Where 24 words are typed. What is wrong with them is told by the element `words-message`. Without a name, they are in no request that a browser would make of the form by itself. */
export const WordsField = ({ field, label, about, isWrong }: { field: RefObject<HTMLTextAreaElement | null>; label: string; about: string; isWrong: boolean }) => (
  <>
    <label for="words">{label}</label>
    <textarea
      ref={field}
      id="words"
      // Neither the browser nor its spelling service is to keep or send them.
      autocomplete="off"
      autocapitalize="none"
      autocorrect="off"
      spellcheck={false}
      translate={false}
      aria-invalid={isWrong || undefined}
      aria-describedby="words-message words-about"
    />
    <small id="words-about">{about}</small>
  </>
)
