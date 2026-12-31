import { prepareZXingModule, purgeZXingModule, readBarcodes } from 'zxing-wasm/reader'
import wasm from 'zxing-wasm/reader/zxing_reader.wasm?url'

// Its default is to download from a public network of files.
const prepare = () => prepareZXingModule({ overrides: { locateFile: () => wasm } })
prepare()

/** Enough for a code that fills a third of the picture, and quick on a modest phone. */
const longestSide = 960
const canvas = document.createElement('canvas')
const context = canvas.getContext('2d', { willReadFrequently: true })

export async function readWithZxing(video: HTMLVideoElement): Promise<string[]> {
  if (!context) throw new Error('No canvas to read the camera from')
  const scale = Math.min(1, longestSide / Math.max(video.videoWidth, video.videoHeight))
  canvas.width = Math.round(video.videoWidth * scale)
  canvas.height = Math.round(video.videoHeight * scale)
  context.drawImage(video, 0, 0, canvas.width, canvas.height)
  const picture = context.getImageData(0, 0, canvas.width, canvas.height)
  // The picture is not left lying in the page.
  canvas.width = canvas.height = 0
  try {
    const codes = await readBarcodes(picture, { formats: ['QRCode'], tryHarder: true })
    return codes.map((code) => code.text)
  } catch (error) {
    // It would remember a failed download for ever.
    purgeZXingModule()
    prepare()
    throw error
  }
}
