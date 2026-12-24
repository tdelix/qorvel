import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import type { PairingLink } from '../crypto/pairing-link.ts'
import { readShortCode, type ShortCode } from '../crypto/short-code.ts'
import { text } from '../language.ts'
import { scan } from './scanner.ts'

/** Which TV to pair with: from its QR code, or from the short code typed. */
type Found = PairingLink | { shortCode: ShortCode }

/** Reads the code the TV shows, with the camera or typed. Nothing is sent. */
export function Pair() {
  const [found, setFound] = useState<Found | null>(null)
  const [isTyping, setTyping] = useState(false)
  const [message, setMessage] = useState('')
  const [isShown, setShown] = useState(document.visibilityState === 'visible')
  const video = useRef<HTMLVideoElement>(null)
  const form = useRef<HTMLFormElement>(null)
  const field = useRef<HTMLInputElement>(null)
  const status = useRef<HTMLParagraphElement>(null)

  useEffect(() => {
    const follow = () => setShown(document.visibilityState === 'visible')
    document.addEventListener('visibilitychange', follow)
    return () => document.removeEventListener('visibilitychange', follow)
  }, [])

  // The camera runs only while its picture is on the screen.
  const isScanning = !found && !isTyping && isShown
  useEffect(() => {
    if (!isScanning || !video.current) return
    return scan(video.current, {
      onCode: setFound,
      onOther: () => setMessage(text('site_pair_other_code')),
      onFailure: (missing) => {
        setMessage(text(missing === 'camera' ? 'site_pair_no_camera' : 'site_pair_no_reader'))
        setTyping(true)
      },
    })
  }, [isScanning])

  // What had the focus is gone.
  useLayoutEffect(() => {
    if (found) status.current?.focus()
  }, [found])

  const change = () => {
    setMessage('')
    setTyping(!isTyping)
    if (isTyping || !form.current) return
    // Within the tap, or a phone does not open its keyboard for the field.
    form.current.hidden = false
    field.current?.focus()
  }

  return (
    <>
      <div class="hero" hidden={isTyping || found !== null}>
        <div class="finder" aria-hidden="true">
          <video ref={video} muted playsInline />
          <i />
        </div>
        <h2>{text('site_pair_aim')}</h2>
        <p>{text('site_pair_private')}</p>
      </div>
      <p ref={status} id="pair-message" class="message" role="status" tabIndex={-1}>
        {found ? text('site_pair_read') : message}
      </p>
      <form
        ref={form}
        class="field"
        hidden={!isTyping || found !== null}
        onSubmit={(event) => {
          event.preventDefault()
          const shortCode = readShortCode(field.current?.value ?? '')
          if (shortCode) setFound({ shortCode })
          else {
            setMessage(text('site_pair_short_wrong'))
            field.current?.focus()
          }
        }}
      >
        <label for="short-code">{text('site_pair_short')}</label>
        <input ref={field} id="short-code" autocomplete="off" autocapitalize="characters" autocorrect="off" spellcheck={false} enterkeyhint="done" aria-invalid={message === text('site_pair_short_wrong') || undefined} aria-describedby="pair-message" />
        <button class="primary">{text('pin_ok')}</button>
      </form>
      {!found && (
        <button type="button" class="secondary" onClick={change}>
          {text(isTyping ? 'site_pair_use_camera' : 'site_pair_use_short')}
        </button>
      )}
      {!found && <p class="trust">{text('site_pair_trust')}</p>}
    </>
  )
}
