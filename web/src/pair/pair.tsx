import { useEffect, useRef, useState } from 'preact/hooks'
import { readShortCode } from '../crypto/short-code.ts'
import { text } from '../language.ts'
import { addresses } from '../navigation.ts'
import type { ShownCode } from '../sync/join-by-pairing.ts'
import { useUnderWay } from '../under-way.ts'
import { Meeting } from './meeting.tsx'
import { scan } from './scanner.ts'

/** Reads the code the TV shows, with the camera or typed, then pairs with that TV. */
export function Pair() {
  const [found, setFound] = useState<ShownCode | null>(null)
  const [isTyping, setTyping] = useState(false)
  useUnderWay(isTyping || found !== null)
  const [message, setMessage] = useState('')
  const [isShown, setShown] = useState(document.visibilityState === 'visible')
  const video = useRef<HTMLVideoElement>(null)
  const form = useRef<HTMLFormElement>(null)
  const field = useRef<HTMLInputElement>(null)

  useEffect(() => {
    const follow = () => setShown(document.visibilityState === 'visible')
    document.addEventListener('visibilitychange', follow)
    return () => document.removeEventListener('visibilitychange', follow)
  }, [])

  // The camera runs only while its picture is on the screen.
  const isScanning = found === null && !isTyping && isShown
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

  const change = () => {
    setMessage('')
    setTyping(!isTyping)
    if (isTyping || !form.current) return
    // Within the tap, or a phone does not open its keyboard for the field.
    form.current.hidden = false
    field.current?.focus()
  }

  if (found) {
    const again = () => {
      setMessage('')
      setTyping(false)
      setFound(null)
    }
    return <Meeting found={found} onAgain={again} />
  }
  return (
    <>
      <div class="hero" hidden={isTyping}>
        <div class="finder" aria-hidden="true">
          <video ref={video} muted playsInline />
          <i />
        </div>
        <h2>{text('site_pair_aim')}</h2>
        <p>{text('site_pair_private')}</p>
      </div>
      <p id="pair-message" class="message" role="status">
        {message}
      </p>
      <form
        ref={form}
        class="field"
        hidden={!isTyping}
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
        <input ref={field} id="short-code" autocomplete="off" autocapitalize="characters" autoCorrect="off" spellcheck={false} enterkeyhint="done" aria-invalid={message === text('site_pair_short_wrong') || undefined} aria-describedby="pair-message" />
        <button class="primary">{text('pin_ok')}</button>
      </form>
      <button type="button" class="secondary" onClick={change}>
        {text(isTyping ? 'site_pair_use_camera' : 'site_pair_use_short')}
      </button>
      <a class="secondary" href={addresses.words}>
        {text('vault_storage_by_words')}
      </a>
      <p class="trust">{text('site_pair_trust')}</p>
    </>
  )
}
