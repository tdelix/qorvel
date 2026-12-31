import { useEffect, useRef, useState } from 'preact/hooks'
import { WrongClock } from '../clock.ts'
import { openOwnDevice } from '../device-store.ts'
import { WithVault } from '../home/vault.tsx'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import { problemOf, sendChanges, type SendingProblem } from '../sync/sending.ts'
import { StorageRefusal } from '../sync/storage.ts'
import type { TextValues } from '../texts/index.ts'
import { InvalidEntry, resolveEntry, xtreamLink, type EntryProblem, type ResolvedSource, type SourceEntry, type SourceType } from './source-entry.ts'
import { nameOfFile, RefusedFile, sealFile, type FileProblem, type SealedFile } from './source-file.ts'
import { forgetFile, keepFile, keepSource } from './source-store.ts'
import { useUnderWay } from '../under-way.ts'

export const AddSource = () => <WithVault>{() => <SourceForm />}</WithVault>

const empty = { name: '', server: '', username: '', password: '', url: '', portal: '', mac: '', serialNumber: '' }
type Typed = typeof empty
type Field = keyof Typed

/** Names of formats, the same in every language. */
const typeNames: Record<SourceType, string> = { XTREAM: 'Xtream', M3U: 'M3U', STALKER: 'Stalker' }
const types = Object.keys(typeNames) as SourceType[]

type PlainText = { [Key in keyof TextValues]: TextValues[Key] extends [] ? Key : never }[keyof TextValues]
const labels: Record<Field, PlainText> = {
  server: 'source_server_label',
  username: 'source_username_label',
  password: 'source_password_label',
  url: 'source_address_label',
  portal: 'source_portal_label',
  mac: 'source_mac_label',
  serialNumber: 'source_serial_label',
  name: 'site_source_name',
}
/** The address first: the others are of use only with it. */
const fieldsOf: Record<SourceType, Field[]> = {
  XTREAM: ['server', 'username', 'password'],
  M3U: ['url'],
  STALKER: ['portal', 'mac', 'serialNumber'],
}
const problems: Record<EntryProblem, PlainText> = {
  missing: 'source_error_missing',
  address: 'site_source_address_wrong',
  portal: 'site_source_portal_short',
  mac: 'source_error_mac',
  credential: 'source_error_credential',
}

const fileProblems: Record<FileProblem, PlainText> = { large: 'site_source_file_large', wrong: 'site_source_file_wrong' }
const sendingProblems: Record<SendingProblem, PlainText> = {
  away: 'site_source_file_away',
  full: 'site_source_file_full',
  clock: 'site_source_not_saved',
  out: 'site_out',
  failed: 'site_source_not_kept',
}

/** What is typed is in the memory of this screen alone until it is sealed: leaving the screen forgets it. */
function SourceForm() {
  const [type, setType] = useState<SourceType>('XTREAM')
  const [typed, setTyped] = useState(empty)
  useUnderWay()
  const [isLinkRead, setLinkRead] = useState(false)
  const [wrong, setWrong] = useState<{ message: string; field: Field | null } | null>(null)
  const [isSaving, setSaving] = useState(false)
  const [file, setFile] = useState<File | null>(null)
  const isFile = type === 'M3U' && file !== null
  const chooser = useRef<HTMLInputElement>(null)
  /** The chosen file as the storage may have it already: trying again gives it the same one. */
  const sealed = useRef<SealedFile | null>(null)
  /** At once: the button is drawn disabled a moment after the first tap. */
  const isTaken = useRef(false)
  const isShown = useRef(true)
  useEffect(
    () => () => {
      isShown.current = false
      if (!isTaken.current) drop()
    },
    [],
  )
  const inputs = useRef<Partial<Record<Field, HTMLInputElement | null>>>({})

  const change = (field: Field, value: string) => {
    setWrong(null)
    setLinkRead(false)
    // A link comes at once; one typed letter by letter is read when the field is left, not at the first letter of its password.
    if (field === 'server' && value.length > typed.server.length + 1 && fill(value)) return
    setTyped((before) => ({ ...before, [field]: value }))
  }
  /** Puts what a `get.php` link holds in the fields of an Xtream account. */
  const fill = (link: string): boolean => {
    const account = xtreamLink(link)
    if (!account) return false
    setTyped((before) => ({ ...before, ...account, url: '' }))
    setType('XTREAM')
    setLinkRead(true)
    return true
  }

  /** No source is to name the file that was tried. */
  const drop = () => {
    if (sealed.current) void forgetFile(sealed.current)
    sealed.current = null
  }
  const choose = (chosen: File | null) => {
    drop()
    setFile(chosen)
    setWrong(null)
  }

  const save = async () => {
    if (isTaken.current) return
    if (isFile) return keep(() => saveFile(file))
    let source: ResolvedSource
    try {
      source = resolveEntry(entryOf(type, typed), typed.name)
    } catch (error) {
      if (!(error instanceof InvalidEntry)) throw error
      const field = faultyField(error.why, type, typed)
      setWrong({ message: text(problems[error.why]), field })
      inputs.current[field]?.focus()
      return
    }
    await keep(async () => {
      try {
        const former = await keepSource(source)
        return former === null ? null : text('site_source_there', former)
      } catch (error) {
        return text(error instanceof WrongClock ? 'site_source_not_saved' : 'site_source_not_kept')
      }
    })
  }
  /** Why the file was not kept, null when it was. */
  const saveFile = async (chosen: File): Promise<string | null> => {
    try {
      const own = await openOwnDevice()
      if (!own) return text('site_source_not_kept')
      try {
        if (sealed.current?.vault !== own.keyring.vault) sealed.current = await sealFile(chosen, own.keyring)
      } finally {
        own.keyring.close()
      }
      await keepFile(nameOfFile(typed.name, chosen), sealed.current)
      sealed.current = null
      return null
    } catch (error) {
      if (error instanceof RefusedFile) return text(fileProblems[error.why])
      const problem = problemOf(error)
      return text(problem === 'failed' && error instanceof StorageRefusal ? 'site_source_file_refused' : sendingProblems[problem])
    }
  }
  /** Shows what `saving` refuses, or leaves for the sources. */
  const keep = async (saving: () => Promise<string | null>) => {
    isTaken.current = true
    setSaving(true)
    const refusal = await saving()
    // Once kept, it stays taken: a press while the screen goes away would add the source again.
    if (refusal !== null) {
      isTaken.current = false
      if (!isShown.current) drop()
      setWrong({ message: refusal, field: null })
      setSaving(false)
      return
    }
    void sendChanges()
    // Going back from there does not come back to an empty form. Whoever left meanwhile stays where they are.
    if (isShown.current && location.hash === addresses.addSource) location.replace(addresses.sources)
  }

  const input = (field: Field) => (
    <div key={field} class="field">
      <label for={`source-${field}`}>{text(labels[field])}</label>
      {/* Without a name, a field is in no request that a browser would make of the form by itself. */}
      <input
        ref={(element) => {
          inputs.current[field] = element
        }}
        id={`source-${field}`}
        {...(field === 'password' ? { type: 'password' as const } : { type: 'text' as const })}
        inputMode={field === 'server' || field === 'url' || field === 'portal' ? 'url' : 'text'}
        autocomplete={field === 'password' ? 'new-password' : 'off'}
        autocapitalize={field === 'name' ? 'sentences' : 'none'}
        autocorrect="off"
        spellcheck={false}
        enterkeyhint="done"
        aria-invalid={wrong?.field === field || undefined}
        aria-describedby={wrong?.field === field ? 'source-wrong' : undefined}
        value={typed[field]}
        onInput={(event) => change(field, event.currentTarget.value)}
        onBlur={() => {
          if (field === 'server') fill(typed.server)
        }}
      />
    </div>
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
      <div class="segments" role="group" aria-label={text('site_source_type')}>
        {types.map((one) => (
          <button
            key={one}
            type="button"
            aria-pressed={one === type}
            onClick={() => {
              setType(one)
              setWrong(null)
              setLinkRead(false)
            }}
          >
            {typeNames[one]}
          </button>
        ))}
      </div>
      {!isFile && fieldsOf[type].map(input)}
      {type === 'M3U' && (
        <>
          {/* Any file: phones grey out lists whose type they do not know. Without a name, it is in no request either. */}
          <input
            ref={chooser}
            type="file"
            hidden
            onChange={(event) => {
              const chosen = event.currentTarget.files?.[0]
              // The same one may be chosen again, once changed.
              event.currentTarget.value = ''
              if (chosen) choose(chosen)
            }}
          />
          {file && <p class="name">{file.name}</p>}
          <button type="button" class="secondary" disabled={isSaving} onClick={() => (file ? choose(null) : chooser.current?.click())}>
            {text(file ? 'site_source_file_remove' : 'site_source_file_choose')}
          </button>
        </>
      )}
      {input('name')}
      <div role="status">
        {type === 'M3U' && !file && xtreamLink(typed.url) && <p class="hint">{text('site_source_link_found')}</p>}
      </div>
      {type === 'M3U' && !file && xtreamLink(typed.url) && (
        <button type="button" class="secondary" onClick={() => fill(typed.url)}>
          {text('site_source_as_xtream')}
        </button>
      )}
      <p class="hint">{text('site_source_private')}</p>
      <p id="source-wrong" class="wrong" role="alert">
        {wrong?.message}
      </p>
      {/* Not `disabled`, which would take the focus from it: pressed again, it does nothing. */}
      <button class="primary" aria-disabled={isSaving || undefined}>
        {text('site_source_save')}
      </button>
      <div role="status">{isSaving && isFile && <p class="hint">{text('site_unsent_sending')}</p>}</div>
      {/* Below the button: a link is read when it is pressed too, and it is not to move from under the finger. */}
      <div role="status">{isLinkRead && <p class="hint">{text('site_source_link_read')}</p>}</div>
    </form>
  )
}

function entryOf(type: SourceType, { server, username, password, url, portal, mac, serialNumber }: Typed): SourceEntry {
  if (type === 'XTREAM') return { type, server, username, password }
  return type === 'M3U' ? { type, url } : { type, portal, mac, serialNumber }
}

function faultyField(why: EntryProblem, type: SourceType, typed: Typed): Field {
  if (why === 'mac') return 'mac'
  const address = fieldsOf[type][0]!
  return why === 'missing' ? (fieldsOf[type].find((field) => field !== 'serialNumber' && !typed[field].trim()) ?? address) : address
}
