import { text } from '../language.ts'

/** One thing that would change, in words. */
export type ChangeTold = { key: string; name: string; before: string; after: string }

/** All that a device would have instead, one after the other, before anything is written. */
export const ChangesTold = ({ changes }: { changes: ChangeTold[] }) => (
  <ul class="changes">
    {changes.map(({ key, name, before, after }) => (
      <li key={key}>
        <b>{name}</b>
        <span>
          <s>{before}</s> <span aria-hidden="true">→</span> <span class="heard">{text('site_change_becomes')}</span> <strong>{after}</strong>
        </span>
      </li>
    ))}
  </ul>
)
