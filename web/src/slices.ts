/** How long the page is kept from what is typed: less than what it draws again in. */
const sliceMillis = 8

/** Gives `take` each of `all`, a little at a time for the page to answer in between. False when `isLeft` ended it. What `all` computes at once is not cut. */
export async function inSlices<One>(all: Iterable<One>, take: (one: One) => void, isLeft: () => boolean): Promise<boolean> {
  let until = performance.now() + sliceMillis
  for (const one of all) {
    take(one)
    if (performance.now() < until) continue
    await new Promise((resolve) => setTimeout(resolve))
    if (isLeft()) return false
    until = performance.now() + sliceMillis
  }
  return !isLeft()
}
