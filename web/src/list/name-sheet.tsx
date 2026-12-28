import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { text } from '../language.ts'
import type { Overlay, ShownChannel, ShownGroup, Source } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import type { MenuOf } from './item-menu.ts'
import { useUnderWay } from '../under-way.ts'

/** Far above what a line of the list shows. */
const longest = 100

/** A name that is asked for: `proposed` is there already, for what is typed to replace it or to follow it. */
export type NameQuestion = {
  title: string
  about: string | null
  label: string
  proposed: string
  isToReplace: boolean
  /** Whether the name of the provider can come back. */
  hasOriginal: boolean
  /** Why what was typed cannot be taken, null when it can; without it, anything but nothing can. */
  refuse?(typed: string): string | null
  /** For a phone to have its digits ready. */
  isNumber?: boolean
}

/** One made with `channel`, or with all that `about` says. */
export function newGroup(channel: ShownChannel | null, groups: ShownGroup[], about: string | null = null): NameQuestion {
  const taken = new Set(groups.map(({ name }) => name))
  let number = 1
  while (taken.has(text('ask_group_default', number))) number++
  return {
    title: text(channel ? 'menu_new_group_with_channel' : 'menu_new_group'),
    about: channel?.name ?? about,
    label: text('ask_group_name'),
    proposed: text('ask_group_default', number),
    isToReplace: true,
    hasOriginal: false,
  }
}

export function rename({ group, channel }: MenuOf, { writes }: Overlay, delivered: Source[]): NameQuestion {
  const question = { title: text('menu_rename'), isToReplace: false }
  if (!channel) return { ...question, about: null, label: text('ask_group_name'), proposed: group.name ?? '', hasOriginal: false }
  const { source, key, name } = channel
  // The list may show another name than the one delivered: the user's, or one made simpler.
  const its = delivered.find(({ id }) => id === source)?.channels.find((one) => one.key === key)
  const record = `channel_meta/${source}/${key}`
  return {
    ...question,
    about: its ? text('ask_name_delivered', its.name) : null,
    label: text('ask_channel_name'),
    proposed: name,
    hasOriginal: writes.some((write) => write.record === record && write.field === 'name' && (write.value ?? null) !== null),
  }
}

/** Asks for it over the list. `save` is given the name, or null for the one of the provider. */
export function NameSheet({ question, save, close }: { question: NameQuestion; save(name: string | null): void; close(): void }) {
  // As it was asked at first: the list may have another name meanwhile, which would pass this one for typed.
  const [{ title, about, label, proposed, isToReplace, hasOriginal, refuse, isNumber = false }] = useState(question)
  const [typed, type] = useState(proposed)
  useUnderWay()
  const [isAnswered, answered] = useState(false)
  const input = useRef<HTMLInputElement>(null)
  useLayoutEffect(() => {
    input.current!.focus()
    input.current!.setSelectionRange(isToReplace ? 0 : proposed.length, proposed.length)
  }, [])
  const wrong = refuse ? refuse(typed) : typed.trim() === '' ? text('ask_name_missing') : null
  const isWrong = isAnswered && wrong !== null
  const answer = () => {
    if (wrong !== null) {
      answered(true)
      input.current!.focus()
    } else if (!isToReplace && typed === proposed) close()
    else save(typed.trim())
  }
  return (
    <Sheet title={title} close={close}>
      <form
        autocomplete="off"
        noValidate
        onSubmit={(event) => {
          event.preventDefault()
          answer()
        }}
      >
        {about && <p class="about">{about}</p>}
        <div class="field">
          <label for="asked-name">{label}</label>
          <input
            ref={input}
            id="asked-name"
            type="text"
            inputMode={isNumber ? 'numeric' : undefined}
            autocomplete="off"
            autocapitalize="sentences"
            enterkeyhint="done"
            maxLength={Math.max(longest, proposed.length)}
            aria-invalid={isWrong || undefined}
            aria-describedby={isWrong ? 'name-wrong' : undefined}
            value={typed}
            onInput={({ currentTarget }) => {
              type(currentTarget.value)
              answered(false)
            }}
          />
        </div>
        <p id="name-wrong" class="wrong" role="alert">
          {isWrong && wrong}
        </p>
        <button class="primary">{text('ask_save')}</button>
        {hasOriginal && (
          <button type="button" class="secondary" onClick={() => save(null)}>
            {text('ask_name_original')}
          </button>
        )}
      </form>
    </Sheet>
  )
}
