import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { leaveVault, MoreUnsent, unsentChanges } from '../journal-store.ts'
import { plural, text } from '../language.ts'
import { addresses } from '../navigation.ts'

/**
 * Has this browser take its place again with the 24 words, which loses nothing, or pair again as a new device, once the user was told what is lost. Nothing leaves the vault before that: whoever stole a device can take the others out too,
 * and the 24 words then give this one its place back.
 */
export function LeftOut() {
  /** What the user was told is lost, by number. */
  const [lost, setLost] = useState<number[] | null>(null)
  const [isFailed, setFailed] = useState(false)
  const agree = useRef<HTMLButtonElement>(null)
  const isAsked = lost !== null
  // The button that had the focus is gone.
  useLayoutEffect(() => {
    if (isAsked) agree.current?.focus()
  }, [isAsked])
  const look = async () => setLost((await unsentChanges()).counters)
  const leave = async () => {
    try {
      await leaveVault({ counters: lost! })
      location.hash = addresses.pair
    } catch (error) {
      if (!(error instanceof MoreUnsent)) throw error
      // Something more was written meanwhile: to be told first.
      await look()
    }
  }
  const orTold = (act: () => Promise<void>) => () => {
    setFailed(false)
    act().catch(() => setFailed(true))
  }
  return (
    <div class="card">
      <b>{text('site_out')}</b>
      <small>{text('site_out_about')}</small>
      <small>{text('site_out_words')}</small>
      <a class="primary" href={addresses.words}>
        {text('vault_storage_by_words')}
      </a>
      {isAsked && <small>{text('site_out_former')}</small>}
      {isAsked && lost.length > 0 && <small class="lost">{plural('site_out_lost', lost.length)}</small>}
      {isFailed && <small class="lost">{text('site_vault_closed')}</small>}
      {isAsked ? (
        <button key="leave" ref={agree} type="button" class="secondary" onClick={orTold(leave)}>
          {text('site_out_leave')}
        </button>
      ) : (
        <button key="look" type="button" class="secondary" onClick={orTold(look)}>
          {text('site_out_link')}
        </button>
      )}
    </div>
  )
}
