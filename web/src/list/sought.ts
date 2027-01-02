import { useEffect, useState } from 'preact/hooks'
import { Finder } from '../search-places.ts'
import { Findable, queryOf, type ShownChannel, type ShownGroup } from '../shared/shared.mjs'
import { inSlices } from '../slices.ts'

const names = new WeakMap<ShownChannel, Findable>()
function findable(channel: ShownChannel): Findable {
  let its = names.get(channel)
  if (!its) names.set(channel, (its = new Findable(channel.name)))
  return its
}

/** Every channel of `groups` once. */
function* channelsOf(groups: ShownGroup[]): Generator<ShownChannel> {
  const met = new Set<string>()
  for (const { channels } of groups) {
    for (const channel of channels) {
      if (met.has(channel.id)) continue
      met.add(channel.id)
      yield channel
    }
  }
}

/** The channels of `groups` that have what is `typed` in their name, null when that asks for nothing: what was found before stays until the rest is. */
export function useSought(typed: string, groups: ShownGroup[]): ShownChannel[] | null {
  const [found, setFound] = useState<ShownChannel[] | null>(null)
  useEffect(() => {
    const query = queryOf(typed)
    if (!query) return setFound(null)
    let isLeft = false
    const finder = new Finder<ShownChannel>(query)
    void inSlices(channelsOf(groups), (channel) => finder.look({ name: findable(channel), item: () => channel }), () => isLeft).then((isWhole) => {
      if (isWhole) setFound(finder.found().map(({ item }) => item()))
    })
    return () => {
      isLeft = true
    }
  }, [typed, groups])
  return found
}
