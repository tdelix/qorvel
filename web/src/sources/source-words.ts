import { plural, text } from '../language.ts'
import { typeNames } from './source-fields.tsx'
import type { SourceDetail } from './source-detail.ts'

const hourMillis = 60 * 60 * 1000

export const typeName = ({ access, isFile }: SourceDetail): string | null => (isFile ? text('site_source_file') : access && (typeNames[access.type as keyof typeof typeNames] ?? access.type))

export const refreshName = (millis: number): string => plural('sources_every_hours', Math.round((millis / hourMillis) * 100) / 100)

export function offsetName(minutes: number): string {
  if (minutes === 0) return text('sources_offset_none')
  const [hours, rest] = [Math.floor(Math.abs(minutes) / 60), Math.abs(minutes) % 60]
  return `${minutes < 0 ? '−' : '+'}${hours}:${String(rest).padStart(2, '0')}`
}

const among = (offered: number[], current: number) => [...new Set([...offered, current])].sort((one, other) => one - other)
/** What may be chosen, as on a TV, and what is there now whatever it is. */
export const refreshes = (current: number): number[] => among([6, 12, 24, 48, 168].map((hours) => hours * hourMillis), current)
/** As far as a time zone may be from another most often. */
export const offsets = (current: number): number[] => among(Array.from({ length: 49 }, (_, at) => (at - 24) * 30), current)
