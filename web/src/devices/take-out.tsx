import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import type { Identifier } from '../crypto/identifier.ts'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import { allowedIfMissing } from '../profiles/lock.ts'
import { pendingRemovals, removals, type Removals } from '../removal-store.ts'
import { Sheet } from '../sheet.tsx'
import { revoke, sending } from '../sync/sending.ts'
import { addedBy, hasLike, isBrowser, type Vault } from './members.ts'

/** Those that the user takes out, of before this page included. One that is out leaves `leaving` only once `vault`, read after that, says so. */
export function useRemovals(vault: Vault): Removals {
  const { ended } = sending.value
  const seen = useRef({ vault, leaving: new Set<Identifier>() })
  useEffect(() => {
    pendingRemovals().catch((error: unknown) => console.warn('The devices that are to leave cannot be read', error))
  }, [ended])
  const { leaving, takenOut, refused } = removals.value
  if (seen.current.vault !== vault) seen.current = { vault, leaving: new Set() }
  for (const device of leaving) seen.current.leaving.add(device)
  return { leaving: seen.current.leaving, takenOut, refused }
}

/**
 * Has `device` leave the vault once the user was told what that does, or says that it is about to. Nothing is there for this browser, which does not take itself out, nor once it
 * lost its own place. The devices are shown next, with those that this one had let in.
 */
export function TakeOut({ vault, device }: { vault: Vault; device: Identifier }) {
  const { leaving } = useRemovals(vault)
  const [isAsked, setAsked] = useState(false)
  const [isFailed, setFailed] = useState(false)
  const isGoing = useRef(false)
  const wasAsked = useRef(false)
  const member = vault.members.find(({ identifier }) => identifier === device)
  const isLeaving = leaving.has(device)
  /** The button that had the focus is gone, and maybe all that this shows with it. */
  const goOn = () => {
    if (wasAsked.current && document.activeElement === document.body) document.querySelector('h1')?.focus()
  }
  useLayoutEffect(() => {
    if (isLeaving) goOn()
  }, [isLeaving])
  // Once the page is as it is to be.
  useLayoutEffect(() => () => queueMicrotask(goOn), [])
  if (!member || member.isOut || device === vault.here) return null
  if (isLeaving) return <p class="standing">{text('vault_devices_leaving')}</p>
  if (sending.value.problem === 'out') return null
  const ask = () => {
    setFailed(false)
    setAsked(true)
  }
  const go = async ({ detail }: MouseEvent) => {
    // The second click of the two that opened the question answers nothing.
    if (detail > 1 || isGoing.current) return
    isGoing.current = wasAsked.current = true
    try {
      if (!(await allowedIfMissing())) return void (isGoing.current = wasAsked.current = false)
      await revoke(vault.identifier, [device])
    } catch (error) {
      console.error('A removal was not kept', error)
      isGoing.current = wasAsked.current = false
      return setFailed(true)
    }
    isGoing.current = false
    setAsked(false)
    location.hash = addresses.devices
  }
  const facts = [isBrowser(member) && text('site_device_browser'), addedBy(member, vault)].filter(Boolean).join(' · ')
  return (
    <>
      <button type="button" class="secondary lost" aria-label={`${text('vault_devices_remove')} · ${member.name}`} onClick={ask}>
        {text('vault_devices_remove')}
      </button>
      {isAsked && (
        <Sheet title={text('vault_devices_remove_ask', member.name)} leave={text('vault_devices_keep')} isCareful close={() => setAsked(false)}>
          <p class="about">{facts}</p>
          {hasLike(member, vault) && <p>{text('vault_device_same_name')}</p>}
          <p>{text('vault_devices_remove_what')}</p>
          <p>{text('vault_devices_remove_set')}</p>
          <p>{text('vault_devices_remove_lost')}</p>
          <p class="wrong" role="alert">
            {isFailed && text('organize_failed')}
          </p>
          <button type="button" class="secondary lost" onClick={(event) => void go(event)}>
            {text('vault_devices_remove')}
          </button>
        </Sheet>
      )}
    </>
  )
}
