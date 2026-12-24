import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { mkdtemp, rm } from 'node:fs/promises'
import { createServer, request as ask, type RequestListener } from 'node:http'
import type { AddressInfo } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { serverJars } from '../scripts/server-jars.ts'

const jars = join(import.meta.dirname, '../..', serverJars)

export type RealServer = {
  creationCode: string
  /** Hands a request to the server, as the proxy in front of it does. */
  api: RequestListener
  /** How many streams of changes are open, and a cut of them all, as a proxy that restarts does. */
  streams(): number
  cutStreams(): void
  /** Everything it wrote, in its log and beside. */
  log(): string
}

/** Runs the storage server in an empty folder, for the time of `use`. `quotaMebibytes` is all that a vault may keep there. */
export async function withRealServer(use: (server: RealServer) => Promise<void>, { quotaMebibytes = 1024 } = {}): Promise<void> {
  const data = await mkdtemp(join(tmpdir(), 'qorvel-server-'))
  const port = await freePort()
  const creationCode = 'the code of the tests'
  const env = { PATH: process.env['PATH'], QORVEL_MODULES: 'sync', QORVEL_PORT: String(port), QORVEL_DATA: data, QORVEL_CREATION_CODE: creationCode, QORVEL_QUOTA_MIB: String(quotaMebibytes) }
  const server = spawn('java', ['-cp', join(jars, '*'), 'io.github.zimbrel.qorvel.server.MainKt'], { env })
  let log = ''
  for (const output of [server.stdout, server.stderr]) output.on('data', (piece) => (log += piece))
  server.on('error', (error) => (log += error))
  const ended = new Promise((resolve) => server.on('close', resolve))
  try {
    await answering(port, () => server.exitCode === null && server.pid !== undefined, () => log)
    const open = new Set<() => void>()
    const api: RequestListener = (request, response) => {
      const { method, url, headers } = request
      const onward = ask({ host: '127.0.0.1', port, method, path: url, headers }, (answer) => {
        response.writeHead(answer.statusCode!, answer.headers)
        // Whoever waits for the first event has to know that it is heard.
        response.flushHeaders()
        answer.pipe(response)
        if (!url!.endsWith('/changes')) return
        const cut = () => response.destroy()
        open.add(cut)
        response.on('close', () => open.delete(cut))
      })
      response.on('close', () => onward.destroy())
      onward.on('error', () => response.destroy())
      request.pipe(onward)
    }
    await use({ creationCode, api, streams: () => open.size, cutStreams: () => open.forEach((cut) => cut()), log: () => log })
  } finally {
    server.kill()
    await ended
    await rm(data, { recursive: true })
  }
}

async function freePort(): Promise<number> {
  const probe = createServer().listen(0, '127.0.0.1')
  await once(probe, 'listening')
  const { port } = probe.address() as AddressInfo
  probe.close()
  await once(probe, 'close')
  return port
}

async function answering(port: number, isRunning: () => boolean, log: () => string): Promise<void> {
  for (let tries = 0; tries < 150 && isRunning(); tries++) {
    const isUp = await fetch(`http://127.0.0.1:${port}/api/v1/`).then(() => true, () => false)
    if (isUp) return
    await new Promise((resolve) => setTimeout(resolve, 200))
  }
  throw new Error(`the server did not start:\n${log()}`)
}
