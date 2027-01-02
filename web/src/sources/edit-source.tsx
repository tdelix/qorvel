import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { WrongClock } from '../clock.ts'
import type { Identifier } from '../crypto/identifier.ts'
import { text } from '../language.ts'
import { editSourceAddress, sourceAddress } from '../navigation.ts'
import { sendChanges } from '../sync/sending.ts'
import { useUnderWay } from '../under-way.ts'
import type { SourceDetail } from './source-detail.ts'
import { InvalidEntry, xtreamLink, type SourceType } from './source-entry.ts'
import { entryOf, faultyField, fieldsOf, nothingTyped, problems, SourceInput, type Field, type Wrong } from './source-fields.tsx'
import { OneSource, ToChange } from './source-screen.tsx'
import { editSource } from './source-store.ts'
import { offsetName, offsets, refreshes, refreshName } from './source-words.ts'
import { tellOn } from './told-next.tsx'

export const EditSource = () => (
  <OneSource>
    {(vault, source) => (
      <ToChange vault={vault}>
        <Editing key={source.id} vault={vault.vault.identifier} source={source} />
      </ToChange>
    )}
  </OneSource>
)

/** The form of the source as it was when it opened, then as it is once what opens it was found to have changed meanwhile: what was typed for the former one is let go. */
function Editing({ vault, source }: { vault: Identifier; source: SourceDetail }) {
  const [{ shown, times }, open] = useState({ shown: source, times: 0 })
  return <EditForm key={times} vault={vault} shown={shown} isAgain={times > 0} openAgain={(shown) => open({ shown, times: times + 1 })} />
}

/** What is typed is in the memory of this screen alone until it is sealed: leaving the screen forgets it. Of what is there, only the name is shown: the rest is said to stay. */
function EditForm({ vault, shown, isAgain, openAgain }: { vault: Identifier; shown: SourceDetail; isAgain: boolean; openAgain(now: SourceDetail): void }) {
  const { access, isFile } = shown
  const type = access?.type as SourceType | undefined
  const [typed, setTyped] = useState({ ...nothingTyped, name: shown.name })
  const hasSerial = access?.secrets.some(({ name, value }) => name === 'serial_number' && value !== '') ?? false
  const [isSerialGone, setSerialGone] = useState(false)
  const [offsetMinutes, setOffset] = useState(shown.offsetMinutes)
  const [refreshMillis, setRefresh] = useState(shown.refreshMillis)
  const [wrong, setWrong] = useState<Wrong | null>(isAgain ? { message: text('site_source_changed'), field: null } : null)
  const alert = useRef<HTMLParagraphElement>(null)
  // The button that had the focus is gone with the former form.
  useLayoutEffect(() => {
    if (isAgain) alert.current?.focus()
  }, [])
  const [isLinkRead, setLinkRead] = useState(false)
  const [isSaving, setSaving] = useState(false)
  const isTaken = useRef(false)
  const isHere = useRef(true)
  useEffect(() => () => void (isHere.current = false), [])
  const inputs = useRef<Partial<Record<Field, HTMLInputElement | null>>>({})
  useUnderWay()

  /** Puts what a `get.php` link holds in the fields of an Xtream account. */
  const fill = (link: string): boolean => {
    const account = type === 'XTREAM' ? xtreamLink(link) : null
    if (!account) return false
    setTyped((before) => ({ ...before, ...account }))
    setLinkRead(true)
    return true
  }
  const change = (field: Field, value: string) => {
    setWrong(null)
    setLinkRead(false)
    // As when a source is added.
    if (field === 'server' && value.length > typed.server.length + 1 && fill(value)) return
    setTyped((before) => ({ ...before, [field]: value }))
  }

  const save = async () => {
    if (isTaken.current) return
    isTaken.current = true
    setSaving(true)
    const refuse = (message: string, field: Field | null = null) => {
      isTaken.current = false
      setSaving(false)
      setWrong({ message, field })
      if (field) inputs.current[field]?.focus()
    }
    if (!typed.name.trim()) return refuse(text('ask_name_missing'), 'name')
    const isOpenedOtherwise = type !== undefined && (isSerialGone || fieldsOf[type].some((field) => typed[field].trim()))
    try {
      const edited = await editSource(vault, shown, { name: typed.name, entry: isOpenedOtherwise ? entryOf(type, typed) : null, isSerialGone, offsetMinutes, refreshMillis })
      if (edited.kind === 'changed') return openAgain(edited.now)
      if (edited.kind === 'gone') return refuse(text('site_source_gone'))
      if (edited.kind === 'there') return refuse(text('site_source_there', edited.name))
      if (edited.kind === 'kept') void sendChanges()
      // Whoever left meanwhile stays where they are.
      if (!isHere.current || location.hash !== editSourceAddress(shown.id)) return
      if (edited.kind === 'kept') tellOn('source', () => text(edited.isMoved ? 'site_source_moved' : 'site_source_edited'))
      location.replace(sourceAddress(shown.id))
    } catch (error) {
      if (error instanceof InvalidEntry && type) return refuse(text(problems[error.why]), faultyField(error.why, type, typed))
      refuse(text(error instanceof WrongClock ? 'organize_wrong_time' : 'organize_failed'))
    }
  }

  const input = (field: Field) => (
    <SourceInput
      key={field}
      field={field}
      value={typed[field]}
      wrong={wrong}
      {...(field === 'name' && { label: 'sources_name' as const })}
      {...(field !== 'name' && { placeholder: text('site_source_unchanged'), about: 'source-blank' })}
      {...(type && field === fieldsOf[type][0] && { note: text('site_source_whole_address') })}
      input={(element) => {
        inputs.current[field] = element
      }}
      change={(value) => change(field, value)}
      leave={() => {
        if (field === 'server') fill(typed.server)
      }}
    />
  )

  return (
    <form
      autocomplete="off"
      noValidate
      onSubmit={(event) => {
        event.preventDefault()
        void save()
      }}
    >
      {input('name')}
      {type && (
        <>
          <p id="source-blank" class="hint">
            {text('site_source_blank')}
          </p>
          {fieldsOf[type].filter((field) => !(field === 'serialNumber' && isSerialGone)).map(input)}
          {hasSerial && (
            <div class="ticks">
              <label>
                <input type="checkbox" checked={isSerialGone} onChange={({ currentTarget }) => setSerialGone(currentTarget.checked)} />
                <span>{text('site_source_serial_clear')}</span>
              </label>
            </div>
          )}
          <p class="hint">{text('sources_move_message')}</p>
        </>
      )}
      {isFile && <p class="hint">{text('site_source_file_edit')}</p>}
      {!type && !isFile && <p class="hint">{text('site_source_no_access')}</p>}
      {!isFile && <Choice name="interval" label={text('sources_interval')} value={refreshMillis} among={refreshes(shown.refreshMillis)} nameOf={refreshName} choose={setRefresh} />}
      <Choice name="offset" label={text('sources_offset')} about={text('sources_offset_about')} value={offsetMinutes} among={offsets(shown.offsetMinutes)} nameOf={offsetName} choose={setOffset} />
      <p id="source-wrong" ref={alert} class="wrong" role="alert" tabIndex={-1}>
        {wrong?.message}
      </p>
      {/* Not `disabled`, which would take the focus from it: pressed again, it does nothing. */}
      <button class="primary" aria-disabled={isSaving || undefined}>
        {text('site_source_save')}
      </button>
      <div role="status">{isLinkRead && <p class="hint">{text('site_source_link_read')}</p>}</div>
    </form>
  )
}

function Choice({ name, label, about, value, among, nameOf, choose }: { name: string; label: string; about?: string; value: number; among: number[]; nameOf(value: number): string; choose(value: number): void }) {
  const id = `source-${name}`
  return (
    <div class="field">
      <label for={id}>{label}</label>
      <select id={id} aria-describedby={about && `${id}-about`} value={value} onChange={({ currentTarget }) => choose(Number(currentTarget.value))}>
        {among.map((one) => (
          <option key={one} value={one}>
            {nameOf(one)}
          </option>
        ))}
      </select>
      {about && <small id={`${id}-about`}>{about}</small>}
    </div>
  )
}
