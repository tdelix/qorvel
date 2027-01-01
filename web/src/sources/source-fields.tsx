import type { Ref } from 'preact'
import { text } from '../language.ts'
import type { TextValues } from '../texts/index.ts'
import type { EntryProblem, SourceEntry, SourceType } from './source-entry.ts'

// What is typed of a source, whether it is a new one or not.

export const nothingTyped = { name: '', server: '', username: '', password: '', url: '', portal: '', mac: '', serialNumber: '' }
export type Typed = typeof nothingTyped
export type Field = keyof Typed

/** Names of formats, the same in every language. */
export const typeNames: Record<SourceType, string> = { XTREAM: 'Xtream', M3U: 'M3U', STALKER: 'Stalker' }

export type PlainText = { [Key in keyof TextValues]: TextValues[Key] extends [] ? Key : never }[keyof TextValues]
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
export const fieldsOf: Record<SourceType, Field[]> = {
  XTREAM: ['server', 'username', 'password'],
  M3U: ['url'],
  STALKER: ['portal', 'mac', 'serialNumber'],
}
export const problems: Record<EntryProblem, PlainText> = {
  missing: 'source_error_missing',
  address: 'site_source_address_wrong',
  portal: 'site_source_portal_short',
  mac: 'source_error_mac',
  credential: 'source_error_credential',
}

export function entryOf(type: SourceType, { server, username, password, url, portal, mac, serialNumber }: Typed): SourceEntry {
  if (type === 'XTREAM') return { type, server, username, password }
  return type === 'M3U' ? { type, url } : { type, portal, mac, serialNumber }
}

export function faultyField(why: EntryProblem, type: SourceType, typed: Typed): Field {
  if (why === 'mac') return 'mac'
  const address = fieldsOf[type][0]!
  return why === 'missing' ? (fieldsOf[type].find((field) => field !== 'serialNumber' && !typed[field].trim()) ?? address) : address
}

/** What went wrong, and in which field when it is of one. */
export type Wrong = { message: string; field: Field | null }

type InputProps = { field: Field; value: string; wrong: Wrong | null; label?: PlainText; placeholder?: string | undefined; about?: string; /** Told under the field, and with it. */ note?: string; input: Ref<HTMLInputElement>; change(value: string): void; leave?(): void }

export function SourceInput({ field, value, wrong, label = labels[field], placeholder, about, note, input, change, leave }: InputProps) {
  const isWrong = wrong?.field === field
  return (
    <div class="field">
      <label for={`source-${field}`}>{text(label)}</label>
      {/* Without a name, a field is in no request that a browser would make of the form by itself. */}
      <input
        ref={input}
        id={`source-${field}`}
        {...(field === 'password' ? { type: 'password' as const } : { type: 'text' as const })}
        inputMode={field === 'server' || field === 'url' || field === 'portal' ? 'url' : 'text'}
        autocomplete={field === 'password' ? 'new-password' : 'off'}
        autocapitalize={field === 'name' ? 'sentences' : 'none'}
        autoCorrect="off"
        spellcheck={false}
        enterkeyhint="done"
        placeholder={placeholder}
        aria-invalid={isWrong || undefined}
        aria-describedby={[isWrong && 'source-wrong', note && `source-${field}-note`, about].filter(Boolean).join(' ') || undefined}
        value={value}
        onInput={(event) => change(event.currentTarget.value)}
        onBlur={leave}
      />
      {note && <small id={`source-${field}-note`}>{note}</small>}
    </div>
  )
}
