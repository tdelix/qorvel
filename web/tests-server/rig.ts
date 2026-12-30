import { request as ask, type RequestListener } from 'node:http'

/** The storage server and the Kotlin device that `:core:syncRig` runs; the ports come from the `webServer` of `playwright.rig.config.ts`. */
const port = (name: string) => {
  const value = process.env[name]
  if (!value) throw new Error(`${name} is not set: run these tests with playwright.rig.config.ts`)
  return value
}

/** Where the server listens (loopback). */
export const serverAddress = () => `http://127.0.0.1:${port('RIG_SERVER_PORT')}`

/**
 * Asks the device of the rig: `/vault`, or `/household` then `/put`, `/source` and `/source/name`, `/write`, `/read`, `/sources`, `/list`, `/elements`, `/gesture`,
 * `/snapshot`, `/sync/start`, `/sync/stop`, `/sync/state`, `/sync/settle`, `/entries`, `/devices`, `/backup`, `/backup/import`, `/backup/restore`, `/words`, and
 * `/pair/` with `show`, `meet`, `admit` and `exclude`.
 */
export async function peer<T = Record<string, unknown>>(method: 'GET' | 'POST', path: string, body?: object): Promise<T> {
  const response = await fetch(`http://127.0.0.1:${port('RIG_CONTROL_PORT')}${path}`, {
    method,
    ...(body && { body: JSON.stringify(body), headers: { 'Content-Type': 'application/json' } }),
  })
  if (!response.ok) throw new Error(`${method} ${path}: ${response.status} ${await response.text()}`)
  return (await response.json()) as T
}

/** Hands a request to the server of the rig, as the proxy in front of it does for the site. */
export const apiOfRig: RequestListener = (request, response) => {
  const { method, url, headers } = request
  const onward = ask({ host: '127.0.0.1', port: Number(port('RIG_SERVER_PORT')), method, path: url, headers }, (answer) => {
    response.writeHead(answer.statusCode!, answer.headers)
    answer.pipe(response)
  })
  onward.on('error', () => response.destroy())
  // A stream that the page left is not to be held.
  response.on('close', () => onward.destroy())
  request.pipe(onward)
}
