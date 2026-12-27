import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { prepareZXingModule as prepareReader, readBarcodes } from 'zxing-wasm/reader'
import { prepareZXingModule as prepareWriter, writeBarcode } from 'zxing-wasm/writer'

const wasm = (path: string) => readFileSync(fileURLToPath(import.meta.resolve(`zxing-wasm/${path}`))).buffer as ArrayBuffer
prepareWriter({ overrides: { wasmBinary: wasm('writer/zxing_writer.wasm') } })
prepareReader({ overrides: { wasmBinary: wasm('reader/zxing_reader.wasm') } })

const [width, height] = [640, 480]

/** A QR code in the middle of a light grey picture, one byte of brightness for each point. */
export async function brightness(text: string): Promise<Uint8Array> {
  const { symbol } = await writeBarcode(text, { format: 'QRCode' })
  const scale = Math.floor((height - 80) / symbol.height)
  const [left, top] = [(width - symbol.width * scale) >> 1, (height - symbol.height * scale) >> 1]
  const picture = new Uint8Array(width * height).fill(210)
  for (let y = 0; y < symbol.height * scale; y++) {
    for (let x = 0; x < symbol.width * scale; x++) {
      picture[(top + y) * width + left + x] = symbol.data[Math.floor(y / scale) * symbol.width + Math.floor(x / scale)] ? 210 : 25
    }
  }
  return picture
}

/** What a camera pointed at this code would film, in the format Chromium takes for its fake camera. */
export async function film(text: string): Promise<Buffer> {
  const grey = Buffer.alloc((width * height) / 2, 128)
  const frame = Buffer.concat([Buffer.from('FRAME\n'), await brightness(text), grey])
  return Buffer.concat([Buffer.from(`YUV4MPEG2 W${width} H${height} F10:1 Ip A1:1 C420jpeg\n`), frame, frame])
}

/** Reads the QR codes of a picture outside the browser. */
export async function readPicture(dataUrl: string): Promise<string[]> {
  const codes = await readBarcodes(Buffer.from(dataUrl.slice(dataUrl.indexOf(',') + 1), 'base64'), { formats: ['QRCode'] })
  return codes.map((code) => code.text)
}
