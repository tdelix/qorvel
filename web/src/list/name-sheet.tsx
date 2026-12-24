import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { text } from '../language.ts'
import type { Overlay, ShownChannel, ShownGroup, Source } from '../shared/shared.mjs'
import { Sheet } from '../sheet.tsx'
import type { MenuOf } from './item-menu.ts'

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
}

export function newGroup(channel: ShownChannel | undefined, groups: ShownGroup[]): NameQuestion {
  const taken = new Set(groups.map(({ name }) => name))
  let number = 1
  while (taken.has(text('ask_group_default', number))) number++
  return {
    title: text(channel ? 'menu_new_group_with_channel' : 'menu_new_group'),
    about: channel?.name ?? null,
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
  const [{ title, about, label, proposed, isToReplace, hasOriginal }] = useState(question)
  const [typed, type] = useState(proposed)
  const [isMissing, miss] = useState(false)
  const input = useRef<HTMLInputElement>(null)
  useLayoutEffect(() => {
    input.current!.focus()
    input.current!.setSelectionRange(isToReplace ? 0 : proposed.length, proposed.length)
  }, [])
  const answer = () => {
    const name = typed.trim()
    if (name === '') {
      miss(true)
      input.current!.focus()
    } else if (!isToReplace && typed === proposed) close()
    else save(name)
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
            autocomplete="off"
            autocapitalize="sentences"
            enterkeyhint="done"
            maxLength={Math.max(longest, proposed.length)}
            aria-invalid={isMissing || undefined}
            aria-describedby={isMissing ? 'name-wrong' : undefined}
            value={typed}
            onInput={({ currentTarget }) => {
              type(currentTarget.value)
              miss(false)
            }}
          />
        </div>
        <p id="name-wrong" class="wrong" role="alert">
          {isMissing && text('ask_name_missing')}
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
