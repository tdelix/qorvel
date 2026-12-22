import { createServer, type Server } from 'node:http'
import { readFile } from 'node:fs/promises'
import { extname, join } from 'node:path'
import type { AddressInfo } from 'node:net'
import { serverHeaders } from '../server-headers.ts'

const types: Record<string, string> = {
  '.css': 'text/css',
  '.html': 'text/html',
  '.js': 'text/javascript',
  '.json': 'application/json',
  '.png': 'image/png',
  '.svg': 'image/svg+xml',
  '.woff2': 'font/woff2',
}

/** Serves a built site the way the server does, from a folder a test can replace, and can go away. */
export class SiteServer {
  readonly asked: string[] = []
  folder: string
  private server: Server | undefined
  private port = 0

  constructor(folder: string) {
    this.folder = folder
  }

  get address(): string {
    return `http://127.0.0.1:${this.port}`
  }

  async start(): Promise<void> {
    this.server = createServer(async (request, response) => {
      const path = new URL(request.url ?? '/', 'http://localhost').pathname
      this.asked.push(path)
      for (const [name, value] of Object.entries(serverHeaders)) response.setHeader(name, value)
      if (path.startsWith('/v1/')) return response.setHeader('Content-Type', 'application/json').end('{"secret":true}')
      try {
        const body = await readFile(join(this.folder, path === '/' ? 'index.html' : path))
        response.setHeader('Content-Type', types[path === '/' ? '.html' : extname(path)] ?? 'application/octet-stream').end(body)
      } catch {
        response.writeHead(404).end()
      }
    })
    await new Promise<void>((resolve) => this.server?.listen(this.port, '127.0.0.1', resolve))
    this.port = (this.server.address() as AddressInfo).port
  }

  async stop(): Promise<void> {
    this.server?.closeAllConnections()
    await new Promise((resolve) => this.server?.close(resolve))
  }
}
