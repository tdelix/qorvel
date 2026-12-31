import { mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { languages } from '../src/texts/index.ts'
import { choose, expectAccessible, expectToFit, open, screens, test } from './checks.ts'
import { film, readPicture } from './qr-picture.ts'

const origin = 'https://vault.example.org'
const bytes = [1, 1, ...Array.from({ length: 64 }, (_, index) => (index * 37) % 256), 0, origin.length, ...Buffer.from(origin)]
const shownByTheTv = `QORVEL:${Buffer.from(bytes).toString('base64url')}`

const folder = mkdtempSync(join(tmpdir(), 'qorvel-camera-'))
const recording = join(folder, 'tv.y4m')
writeFileSync(recording, await film(shownByTheTv))

test.use({
  locale: 'fr-BE',
  launchOptions: async ({ launchOptions }, use) => {
    await use({ ...launchOptions, args: ['--use-fake-device-for-media-stream', `--use-file-for-fake-video-capture=${recording}`] })
  },
})
test.afterAll(() => rmSync(folder, { recursive: true, force: true }))

const status = (page: Page) => page.getByRole('main').getByRole('status')
const field = (page: Page) => page.getByLabel('Code court affiché sur la TV')
const picture = (page: Page) => page.locator('video')

/** Every camera the page opens, to see later whether it was closed. */
const watchCameras = (page: Page) =>
  page.addInitScript(() => {
    // The empty page a test starts from has none.
    if (!navigator.mediaDevices) return
    const cameras: MediaStream[] = []
    const asked: MediaStreamConstraints[] = []
    Object.assign(window, { cameras, asked })
    const getUserMedia = MediaDevices.prototype.getUserMedia
    MediaDevices.prototype.getUserMedia = async function (constraints) {
      asked.push(constraints ?? {})
      const camera = await getUserMedia.call(this, constraints)
      cameras.push(camera)
      return camera
    }
  })
const cameras = (page: Page) => page.evaluate(() => (window as unknown as { cameras: MediaStream[] }).cameras.flatMap((camera) => camera.getTracks().map((track) => track.readyState)))

/** Everything the page asks for, with what it sends. */
function follow(page: Page) {
  const asked: { method: string; path: string; sent: string | null }[] = []
  page.on('request', (request) => {
    const { origin: from, pathname, search } = new URL(request.url())
    if (request.url().startsWith('data:') || request.url() === 'about:blank') return
    asked.push({ method: request.method(), path: from === 'http://127.0.0.1:4173' ? pathname + search : request.url(), sent: request.postData() })
  })
  return asked
}
const ofTheReader = (asked: { path: string }[]) => asked.map(({ path }) => path).filter((path) => path.includes('zxing'))

/** The reader of a browser that has one. This Chromium has none, so the picture is read outside the page. */
async function giveNativeReader(page: Page, works = true) {
  await page.exposeFunction('readPicture', readPicture)
  await page.addInitScript((isWorking) => {
    class BarcodeDetector {
      static getSupportedFormats = async () => ['ean_13', 'qr_code']
      async detect(video: HTMLVideoElement) {
        if (!isWorking) throw new DOMException('Barcode detection service unavailable.', 'NotSupportedError')
        const canvas = Object.assign(document.createElement('canvas'), { width: video.videoWidth, height: video.videoHeight })
        canvas.getContext('2d')!.drawImage(video, 0, 0)
        const texts = await (window as unknown as { readPicture(url: string): Promise<string[]> }).readPicture(canvas.toDataURL())
        return texts.map((rawValue) => ({ rawValue }))
      }
    }
    Object.assign(window, { BarcodeDetector })
  }, works)
}

/** A reader that finds no code, for the tests of what surrounds it. */
const seeNothing = (page: Page) =>
  page.addInitScript(() => {
    class BarcodeDetector {
      static getSupportedFormats = async () => ['qr_code']
      detect = async () => []
    }
    Object.assign(window, { BarcodeDetector })
  })

test.describe('with a camera', () => {
  test.beforeEach(async ({ page, context }) => {
    await context.grantPermissions(['camera'])
    await watchCameras(page)
  })

  test('the reader of the browser reads the code, and ours is not downloaded', async ({ page }) => {
    await giveNativeReader(page)
    const asked = follow(page)
    await open(page, screens.pair)
    await expect(status(page)).toHaveText(/^Le coffre de cette TV n’est pas à l’adresse de ce site/)
    await expect(status(page)).toBeFocused()
    expect(ofTheReader(asked)).toEqual([])
    expect(await cameras(page)).toEqual(['ended'])
  })

  test('without one, ours is downloaded from the site, and the picture goes nowhere', async ({ page }) => {
    await page.addInitScript(() => Reflect.deleteProperty(window, 'BarcodeDetector'))
    const asked = follow(page)
    await open(page, '/')
    expect(ofTheReader(asked)).toEqual([])
    await open(page, screens.pair)
    await expect(status(page)).toHaveText(/^Le coffre de cette TV n’est pas à l’adresse de ce site/)
    expect(ofTheReader(asked)).toEqual([expect.stringMatching(/^\/assets\/zxing-.*\.js$/), expect.stringMatching(/^\/assets\/zxing_reader-.*\.wasm$/)])
    // Nothing but the files of the site is asked for, and nothing is sent with it.
    for (const { method, path, sent } of asked) {
      expect({ method, sent }).toEqual({ method: 'GET', sent: null })
      expect(path).toMatch(/^\/($|assets\/[\w.-]+$|favicon\.svg$|manifest\.json$|sw\.js$|icons\/[\w.-]+$)/)
    }
    expect(await cameras(page)).toEqual(['ended'])
  })

  test('a reader of the browser that does not work gives way to ours', async ({ page }) => {
    await giveNativeReader(page, false)
    await open(page, screens.pair)
    await expect(status(page)).toHaveText(/^Le coffre de cette TV n’est pas à l’adresse de ce site/)
  })

  test('any other code is told apart, and the camera goes on', async ({ page }) => {
    await page.addInitScript(() => {
      const seen = ['https://example.org/', 'QORVEL:AQE']
      class BarcodeDetector {
        static getSupportedFormats = async () => ['qr_code']
        detect = async () => seen.map((rawValue) => ({ rawValue }))
      }
      Object.assign(window, { BarcodeDetector, show: (text: string) => seen.push(text) })
    })
    await open(page, screens.pair)
    await expect(status(page)).toHaveText('Ce n’est pas un code de QorveL. Visez celui affiché sur la TV.')
    expect(await cameras(page)).toEqual(['live'])
    await page.evaluate((text) => (window as unknown as { show(text: string): void }).show(text), shownByTheTv)
    await expect(status(page)).toHaveText(/^Le coffre de cette TV n’est pas à l’adresse de ce site/)
  })

  test('the camera is closed as soon as its picture is not looked at', async ({ page }) => {
    await seeNothing(page)
    await open(page, screens.pair)
    await expect.poll(() => cameras(page)).toEqual(['live'])
    await page.getByRole('button', { name: 'Saisir le code court' }).click()
    await expect.poll(() => cameras(page)).toEqual(['ended'])
    await expect(field(page)).toBeFocused()

    await page.getByRole('button', { name: 'Utiliser la caméra' }).click()
    await expect.poll(() => cameras(page)).toEqual(['ended', 'live'])
    await page.evaluate(() => {
      Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true })
      document.dispatchEvent(new Event('visibilitychange'))
    })
    await expect.poll(() => cameras(page)).toEqual(['ended', 'ended'])
    await page.evaluate(() => {
      Reflect.deleteProperty(document, 'visibilityState')
      document.dispatchEvent(new Event('visibilitychange'))
    })
    await expect.poll(() => cameras(page)).toEqual(['ended', 'ended', 'live'])
    await page.getByRole('link', { name: 'Liste' }).click()
    await expect.poll(() => cameras(page)).toEqual(['ended', 'ended', 'ended'])
  })

  test('the camera of the back is asked for, and one that opens after the user left is closed', async ({ page }) => {
    await seeNothing(page)
    await page.addInitScript(() => {
      if (!navigator.mediaDevices) return
      const getUserMedia = MediaDevices.prototype.getUserMedia
      MediaDevices.prototype.getUserMedia = async function (constraints) {
        await new Promise((resolve) => Object.assign(window, { allow: resolve }))
        return getUserMedia.call(this, constraints)
      }
    })
    await open(page, screens.pair)
    await page.getByRole('link', { name: 'Liste' }).click()
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Liste')
    await page.evaluate(() => (window as unknown as { allow(): void }).allow())
    await expect.poll(() => cameras(page)).toEqual(['ended'])
    expect(await page.evaluate(() => (window as unknown as { asked: MediaStreamConstraints[] }).asked)).toMatchObject([{ video: { facingMode: 'environment' } }])
  })

  test('a camera taken away gives way to the short code', async ({ page }) => {
    await seeNothing(page)
    await open(page, screens.pair)
    await expect.poll(() => cameras(page)).toEqual(['live'])
    await page.evaluate(() => (window as unknown as { cameras: MediaStream[] }).cameras[0]!.getTracks()[0]!.dispatchEvent(new Event('ended')))
    await expect(status(page)).toHaveText(/^La caméra n’est pas utilisable/)
    await expect(field(page)).toBeVisible()
    expect(await cameras(page)).toEqual(['ended'])
  })

  test.describe('when the network fails', () => {
    test.use({ expectedProblem: /Failed to load resource|wasm|ArrayBuffer instantiation/ })

    test('the reader that could not be downloaded is downloaded at the next try', async ({ page }) => {
      await page.route('**/*.wasm', (route) => route.abort())
      await open(page, screens.pair)
      await expect(status(page)).toHaveText(/^Le lecteur de code n’a pas pu être téléchargé/)
      expect(await cameras(page)).toEqual(['ended'])
      await page.unroute('**/*.wasm')
      await page.getByRole('button', { name: 'Utiliser la caméra' }).click()
      await expect(status(page)).toHaveText(/^Le coffre de cette TV n’est pas à l’adresse de ce site/)
    })
  })

  for (const theme of ['dark', 'light']) {
    test(`the screen of the camera, ${theme}: as drawn, accessible, whole in every language`, async ({ page }) => {
      await seeNothing(page)
      for (const language of theme === 'dark' ? languages : (['fr'] as const)) {
        await page.goto('/')
        await choose(page, 'theme', theme)
        await choose(page, 'language', language)
        await open(page, screens.pair)
        await expect.poll(() => picture(page).evaluate((video: HTMLVideoElement) => video.videoWidth)).toBe(640)
        if (language === 'fr') await expect(page).toHaveScreenshot(`pair-camera-${theme}.png`)
        await expectAccessible(page, language)
        await expectToFit(page, language)
      }
    })
  }
})

test.describe('with no camera', () => {
  // What Chromium itself writes when the storage of the code is not there.
  test.use({ expectedProblem: /^Failed to load resource/ })

  test('camera refused: the short code is offered', async ({ page }) => {
    await open(page, screens.pair)
    await expect(status(page)).toHaveText('La caméra n’est pas utilisable. Autorisez-la dans le navigateur, ou saisissez le code court affiché sur la TV.')
    await expect(picture(page)).toBeHidden()
    const trust = page.getByText(/^Qui gère le serveur de ce site peut lire tout votre coffre/)
    await expect(trust).toBeVisible()
    await field(page).fill('ABCDE-2345O')
    await field(page).press('Enter')
    await expect(status(page)).toHaveText('Le code compte 10 lettres et chiffres, jamais I, O, 0 ni 1.')
    await expect(field(page)).toHaveAttribute('aria-invalid', 'true')
    await expect(field(page)).toHaveAccessibleDescription(/10 lettres et chiffres/)
    await expect(field(page)).toBeFocused()
    await field(page).fill('abcde 23456')
    await page.getByRole('button', { name: 'Valider' }).click()
    await expect(status(page)).toHaveText(/^Ce code ne mène plus à la TV/)
    await expect(field(page)).toBeHidden()
    await expect(trust).toBeHidden()
  })
})

test('a code read is written nowhere', async ({ page, context }) => {
  await context.grantPermissions(['camera'])
  await open(page, screens.pair)
  await expect(status(page)).toHaveText(/^Le coffre de cette TV n’est pas à l’adresse de ce site/)
  const kept = await page.evaluate(async () => ({ local: { ...localStorage }, session: { ...sessionStorage }, address: location.href, entry: history.state }))
  expect(kept).toEqual({ local: {}, session: {}, address: expect.stringMatching(/#\/pair$/), entry: null })
  const stored = await page.evaluate(async () => {
    const after = <Result>(request: IDBRequest<Result>) => new Promise<Result>((resolve) => (request.onsuccess = () => resolve(request.result)))
    const database = await after(indexedDB.open('qorvel'))
    const names = [...database.objectStoreNames]
    const counts = await Promise.all(names.map((name) => after(database.transaction(name).objectStore(name).count())))
    database.close()
    return counts
  })
  expect(stored).toEqual([0, 0, 0, 0, 0, 0])
})
