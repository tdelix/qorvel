/** The texts of the QR codes seen in the picture the video shows now. */
export type QrReader = (video: HTMLVideoElement) => Promise<string[]>

type Detector = { detect(source: HTMLVideoElement): Promise<{ rawValue: string }[]> }
declare global {
  // Not in every browser, so not in the types of TypeScript.
  var BarcodeDetector: { new (options: { formats: string[] }): Detector; getSupportedFormats(): Promise<string[]> } | undefined
}

async function nativeDetector(): Promise<Detector | null> {
  const { BarcodeDetector: Native } = globalThis
  try {
    // Some browsers have the class and no format at all.
    if (!Native || !(await Native.getSupportedFormats()).includes('qr_code')) return null
    return new Native({ formats: ['qr_code'] })
  } catch {
    return null
  }
}

/** The reader of the browser, or ours, downloaded only then. */
export async function openQrReader(): Promise<QrReader> {
  const own = async () => (await import('./zxing.ts')).readWithZxing
  const detector = await nativeDetector()
  if (!detector) return own()
  let read: QrReader = async (video) => {
    try {
      return (await detector.detect(video)).map((code) => code.rawValue)
    } catch {
      // On Android the reader belongs to the services of the phone, which may be missing or out of order.
      read = await own()
      return read(video)
    }
  }
  return (video) => read(video)
}
