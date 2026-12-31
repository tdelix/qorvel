import type { Identifier } from './crypto/identifier.ts'

/**
 * `rows`, each with those of `files` that its records name, `said` being the records of each row. `files` are the attachments that wait for their entry, and no others: one whose
 * entry the storage has may be deleted since, and naming it would have the row refused for ever. For whoever writes entries, or tells again what waited in others.
 */
export const namingFiles = <Row extends object>(rows: Row[], said: object[][], files: Identifier[]): (Row & { files?: Identifier[] })[] =>
  rows.map((row, index) => {
    const named = files.filter((file) => said[index]!.some((one) => 'field' in one && one.field === 'attachment_id' && 'value' in one && one.value === file))
    return named.length > 0 ? { ...row, files: named } : row
  })
