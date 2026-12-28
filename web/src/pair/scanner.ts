import type { PairingLink } from '../crypto/pairing-link.ts'
import { readPairingCode } from './code.ts'
import { openQrReader } from './qr-reader.ts'

type Listener = {
  onCode: (code: PairingLink) => void
  /** A QR code is in view, and it is not one of the TV. */
  onOther: () => void
  /** No camera or no permission for it, or a reader that could not be downloaded. */
  onFailure: (missing: 'camera' | 'reader') => void
}

const pause = () => new Promise((resolve) => setTimeout(resolve, 150))

/** Shows the camera in the video and looks for the code of the TV, until it is found or the returned function is called. */
export function scan(video: HTMLVideoElement, { onCode, onOther, onFailure }: Listener): () => void {
  let isOver = false
  let camera: MediaStream | null = null

  const stop = () => {
    isOver = true
    camera?.getTracks().forEach((track) => track.stop())
    // Another scan may already be using the video.
    if (camera && video.srcObject === camera) video.srcObject = null
  }
  let missing: 'camera' | 'reader' = 'camera'
  const fail = (what = missing) => {
    if (isOver) return
    stop()
    onFailure(what)
  }
  const run = async () => {
    camera = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment', width: { ideal: 1280 }, height: { ideal: 720 } } })
    // The user may have left while the browser was asking.
    if (isOver) return stop()
    camera.getTracks().forEach((track) => track.addEventListener('ended', () => fail('camera')))
    video.srcObject = camera
    await video.play()
    missing = 'reader'
    const read = await openQrReader()
    while (!isOver) {
      const texts = video.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA ? await read(video) : []
      if (isOver) return
      const code = texts.map(readPairingCode).find((found) => found !== null)
      if (code) {
        stop()
        return onCode(code)
      }
      if (texts.length > 0) onOther()
      await pause()
    }
  }
  run().catch(() => fail())
  return stop
}
