/** The storage server and the Kotlin device that `:core:syncRig` runs; the ports come from the `webServer` of `playwright.rig.config.ts`. */
const port = (name: string) => {
  const value = process.env[name]
  if (!value) throw new Error(`${name} is not set: run these tests with playwright.rig.config.ts`)
  return value
}

/** Where the server listens (loopback). */
export const serverAddress = () => `http://127.0.0.1:${port('RIG_SERVER_PORT')}`

/** Asks the device of the rig: `/vault`, `/write`, `/read`, `/sync/start`, `/sync/stop`, `/sync/state`, `/sync/settle`, `/entries`. */
export async function peer<T = Record<string, unknown>>(method: 'GET' | 'POST', path: string, body?: object): Promise<T> {
  const response = await fetch(`http://127.0.0.1:${port('RIG_CONTROL_PORT')}${path}`, {
    method,
    ...(body && { body: JSON.stringify(body), headers: { 'Content-Type': 'application/json' } }),
  })
  if (!response.ok) throw new Error(`${method} ${path}: ${response.status}`)
  return (await response.json()) as T
}
