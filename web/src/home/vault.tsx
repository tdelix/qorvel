import type { ComponentChildren } from 'preact'
import { useEffect, useState } from 'preact/hooks'
import { text } from '../language.ts'
import { onLeft } from '../leaving.ts'
import { addresses } from '../navigation.ts'
import { sending, writtenOver } from '../sync/sending.ts'
import { readSummary, type VaultSummary } from './vault-summary.ts'

const reloadedName = 'qorvel.reloaded'
/** Another failure this soon after is the same one. */
const sameMillis = 5 * 60_000

/** Why nothing is shown of a vault that does not open, and what to do: another thing once it was tried again. */
export function ClosedVault() {
  const [isStill] = useState(() => {
    try {
      return Date.now() - Number(sessionStorage.getItem(reloadedName)) < sameMillis
    } catch {
      return false
    }
  })
  const reload = () => {
    try {
      sessionStorage.setItem(reloadedName, `${Date.now()}`)
    } catch {
      // The next failure says the same thing.
    }
    location.reload()
  }
  return (
    <>
      <p class="hint">{text(isStill ? 'site_vault_closed_still' : 'site_vault_closed')}</p>
      <button type="button" class="secondary" onClick={reload}>
        {text('site_reload')}
      </button>
    </>
  )
}

export const NotPaired = () => (
  <>
    <p class="hint">{text('site_not_paired')}</p>
    <a class="secondary" href={addresses.pair}>
      {text('site_pair_title')}
    </a>
  </>
)

/** Draws what `children` makes of the vault as it is when the screen opens and after each sending, or why there is none to show: `none` is what there is in a browser that is of no vault. One that is shown stays when it cannot be read again, and goes when any page leaves it. */
export function WithVault({ children, none = <NotPaired /> }: { children: (vault: VaultSummary) => ComponentChildren; none?: ComponentChildren }) {
  const [vault, setVault] = useState<VaultSummary | 'none' | 'closed' | null>(null)
  const { ended } = sending.value
  const written = writtenOver.value
  const [left, setLeft] = useState(0)
  // What is drawn goes at once, with all that it has in memory: the next vault, if any, starts from nothing.
  useEffect(
    () =>
      onLeft(() => {
        setVault(null)
        setLeft((count) => count + 1)
      }),
    [],
  )
  useEffect(() => {
    let isLeft = false
    readSummary().then(
      (read) => {
        if (!isLeft) setVault(read ?? 'none')
      },
      () => {
        if (!isLeft) setVault((shown) => shown ?? 'closed')
      },
    )
    return () => {
      isLeft = true
    }
  }, [ended, written, left])
  if (vault === null) return null
  if (vault === 'none') return <>{none}</>
  if (vault === 'closed') return <ClosedVault />
  return <>{children(vault)}</>
}
