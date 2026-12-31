import type { CDPSession, Locator, Page } from '@playwright/test'

export type Point = { x: number; y: number }
/** A finger as the browser has it, which may take what it does for a scroll: Playwright's own can only tap. */
export class Finger {
  at: Point = { x: 0, y: 0 }
  private readonly page: Page
  private readonly session: CDPSession

  constructor(page: Page, session: CDPSession) {
    this.page = page
    this.session = session
  }

  private send = (type: 'touchStart' | 'touchMove' | 'touchEnd' | 'touchCancel') =>
    this.session.send('Input.dispatchTouchEvent', { type, touchPoints: type === 'touchStart' || type === 'touchMove' ? [this.at] : [] })

  async down(at: Point) {
    this.at = at
    await this.send('touchStart')
  }

  async by(x: number, y: number, steps = 8) {
    const from = this.at
    for (let step = 1; step <= steps; step++) {
      this.at = { x: from.x + (x * step) / steps, y: from.y + (y * step) / steps }
      await this.send('touchMove')
      await this.page.waitForTimeout(16)
    }
  }

  up = () => this.send('touchEnd')
  cancel = () => this.send('touchCancel')
}

/** Where to touch it. */
export const middle = async (its: Locator): Promise<Point> => {
  const { x, y, width, height } = (await its.boundingBox())!
  return { x: x + width / 2, y: y + height / 2 }
}
