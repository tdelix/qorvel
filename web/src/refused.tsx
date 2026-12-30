import { Brand } from './icons.tsx'
import { text } from './language.ts'
import type { Refusal } from './requirements.ts'

/** What takes the place of the whole site where it cannot work. */
export function Refused({ why }: { why: Refusal }) {
  return (
    <main class="refused">
      <Brand />
      <h1>QorveL</h1>
      <p>{text(why === 'insecure' ? 'refused_insecure' : 'refused_browser')}</p>
    </main>
  )
}
