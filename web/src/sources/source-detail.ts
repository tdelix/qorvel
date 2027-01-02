import { readAccess, type Access, type KnownSource, type Overlay } from '../shared/shared.mjs'

/** How often the app refreshes a source until the user chooses. */
export const usualRefreshMillis = 24 * 60 * 60 * 1000

/** What the vault says of a source, but for what it delivers. `access` holds secrets: no screen shows it, and `hostOf` is what can be told of it. */
export type SourceDetail = Pick<KnownSource, 'id' | 'name' | 'index'> & {
  /** Null as long as nothing readable opens it. */
  access: Access | null
  /** Its list is a file that was given to the vault. */
  isFile: boolean
  offsetMinutes: number
  refreshMillis: number
}

export function detailsOf({ sources, writes }: Overlay): SourceDetail[] {
  const said = new Map<string, Map<string, unknown>>()
  for (const { record, field, value } of writes) {
    if (!/^source(_file)?\//.test(record)) continue
    const fields = said.get(record)
    if (fields) fields.set(field, value)
    else said.set(record, new Map([[field, value]]))
  }
  return sources.map(({ id, name, index }) => {
    const [its, file] = [said.get(`source/${id}`), said.get(`source_file/${id}`)]
    const written = its?.get('access')
    const access = typeof written === 'string' ? readAccess(written) ?? null : null
    const whole = (field: string, otherwise: number) => (typeof its?.get(field) === 'number' ? (its.get(field) as number) : otherwise)
    return {
      id,
      name,
      index,
      access,
      // An address that comes takes the place of the file.
      isFile: access === null && typeof file?.get('attachment_id') === 'string',
      offsetMinutes: whole('offset_minutes', 0),
      refreshMillis: whole('refresh_interval_ms', usualRefreshMillis),
    }
  })
}

export const detailOf = (overlay: Overlay, source: string): SourceDetail | null => detailsOf(overlay).find(({ id }) => id === source) ?? null

/**
 * What can be shown of where a source is: its host alone, without the port nor the path, either of which may tell the account at some providers. Another device may have written anything
 * there: nothing is told of what is not a plain host.
 */
export const hostOf = ({ host }: Pick<Access, 'host'>): string => /^([a-z0-9.-]+|\[[0-9a-f:.]+\])(:\d{1,5})?$/i.exec(host ?? '')?.[1] ?? ''
