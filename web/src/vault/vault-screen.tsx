import { useRef, useState } from 'preact/hooks'
import { makeBackup, type MadeBackup, type NoBackup } from '../backup-store.ts'
import { WithVault } from '../home/vault.tsx'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'

/** The backup of the vault, and its 24 words. */
export const VaultScreen = () => (
  <WithVault>
    {() => (
      <>
        <h2>{text('vault_backup_title')}</h2>
        <p class="hint">{text('vault_backup_about')}</p>
        <Download />
        <a class="secondary next" href={addresses.importBackup}>
          {text('vault_backup_import')}
        </a>
        <h2>{text('site_words_title')}</h2>
        <p class="hint">{text('site_code_about')}</p>
        <a class="secondary" href={addresses.newCode}>
          {text('site_code_title')}
        </a>
      </>
    )}
  </WithVault>
)

const problems = { noVault: 'vault_backup_no_vault', clock: 'vault_backup_clock', tooLarge: 'vault_backup_too_large', failed: 'vault_backup_failed' } as const satisfies Record<NoBackup | 'failed', string>

/** `isSecond`: beside something else to do. */
export function Download({ isSecond = false }: { isSecond?: boolean }) {
  const [made, setMade] = useState<Pick<MadeBackup, 'name' | 'isMissing'> | keyof typeof problems | 'busy' | null>(null)
  /** At once: the button is drawn busy a moment after the first tap. */
  const isBusy = useRef(false)
  const download = async () => {
    if (isBusy.current) return
    isBusy.current = true
    setMade('busy')
    try {
      const backup = await makeBackup()
      if (typeof backup !== 'string') give(backup)
      setMade(backup)
    } catch (error) {
      console.warn('No backup was made', error instanceof Error ? error.name : error)
      setMade('failed')
    } finally {
      isBusy.current = false
    }
  }
  return (
    <>
      <button type="button" class={isSecond ? 'secondary' : 'primary'} aria-disabled={made === 'busy' || undefined} onClick={() => void download()}>
        {text('site_backup_download')}
      </button>
      <div role="status">
        {made === 'busy' && <p class="hint">{text('vault_backup_busy')}</p>}
        {typeof made === 'string' && made !== 'busy' && <p class="card">{text(problems[made])}</p>}
        {made !== null && typeof made === 'object' && <p class="card name">{text('site_backup_given', made.name)}</p>}
        {made !== null && typeof made === 'object' && made.isMissing && <p class="card">{text('vault_missing')}</p>}
      </div>
    </>
  )
}

/** Longer than any browser takes to start reading it. */
const keptMillis = 60_000

function give({ name, content }: MadeBackup): void {
  const address = URL.createObjectURL(new Blob([content], { type: 'application/octet-stream' }))
  const link = document.createElement('a')
  link.href = address
  link.download = name
  link.click()
  setTimeout(() => URL.revokeObjectURL(address), keptMillis)
}
