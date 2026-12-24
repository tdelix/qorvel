import type { Page } from '@playwright/test'

/** Runs one of the `actions` that a page of tests puts in its window. */
export function actOn<Actions extends Record<string, (...given: never[]) => unknown>>() {
  return <Name extends keyof Actions>(page: Page, name: Name, ...given: Parameters<Actions[Name]>) =>
    page.evaluate(
      ([action, values]) => (window as unknown as { actions: Record<string, (...values: unknown[]) => unknown> }).actions[action]!(...values),
      [name, given] as [string, unknown[]],
    ) as Promise<Awaited<ReturnType<Actions[Name]>>>
}

export async function openPage(page: Page, address: string): Promise<void> {
  await page.goto(address)
  await page.waitForFunction(() => 'actions' in window)
}
