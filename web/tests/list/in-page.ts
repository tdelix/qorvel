import { expect, type Page } from '@playwright/test'

// What the tests look for in the list, a page of groups then one for each of them, or both side by side with the room for it.

export const groups = (page: Page) => page.locator('.groups li')
/** What they are called, in their order. */
export const titles = (page: Page) => groups(page).locator('b').allTextContents()
export const group = (page: Page, title: string) => groups(page).filter({ has: page.getByText(title, { exact: true }) })
export const lines = (page: Page) => page.locator('.lines li')
/** The names of the channels that are drawn, in their order. */
export const names = (page: Page) => lines(page).locator('b')
export const line = (page: Page, name: string, at = 0) => lines(page).filter({ has: page.getByText(name, { exact: true }) }).nth(at)
export const title = (page: Page) => page.getByRole('heading', { level: 1 })
export const sheet = (page: Page) => page.getByRole('dialog')
export const told = (page: Page) => page.locator('.told')
export const undo = (page: Page) => told(page).getByRole('button', { name: 'Annuler' })
export const thumb = (page: Page) => page.locator('.thumb button')

export async function openGroup(page: Page, name: string): Promise<void> {
  await group(page, name).getByRole('link').click()
  await expect(page.locator('main h2.heard')).toHaveText(name)
}
/** All the groups again, as the arrow at the top leads to them. */
export async function toGroups(page: Page): Promise<void> {
  await page.getByRole('link', { name: 'Retour' }).click()
  await expect(groups(page).first()).toBeVisible()
}
/** Opens the menu of a channel of the group that is open. */
export const openLine = (page: Page, name: string, at = 0) => line(page, name, at).locator('.open').click()
/** That of the group that is open. */
export const openMenu = (page: Page) => page.locator('.cap .more').click()
export const entries = (page: Page) => sheet(page).locator('.menu button').allTextContents()
/** Chooses `entry` in the menu that is open, behind « Masquer… » when that is where it is. */
export async function pick(page: Page, entry: string): Promise<void> {
  if (entry.startsWith('Masquer ') && (await sheet(page).getByRole('button', { name: 'Masquer…', exact: true }).count())) await sheet(page).getByRole('button', { name: 'Masquer…', exact: true }).click()
  await sheet(page).getByRole('button', { name: entry }).click()
}
export const tick = (page: Page, name: string, at = 0) => line(page, name, at).getByRole('checkbox').click()
export const bar = (page: Page) => page.locator('.selection')
export const does = (page: Page, name: string) => bar(page).getByRole('button', { name, exact: true })

/** With the room for the groups beside the channels: those of the group of this name, which is opened if it was not. */
export async function namesOf(page: Page, name: string) {
  const link = group(page, name).getByRole('link')
  if ((await link.getAttribute('aria-current')) !== 'true') await openGroup(page, name)
  return names(page)
}
