import { emptyOverlay, type Overlay } from './shared/shared.mjs'

/** `overlay` as it would be if nobody had written the records that `isLeftOut`: what comes of the others is asked of it. */
export function without({ writes, additions }: Overlay, isLeftOut: (record: string) => boolean): Overlay {
  return emptyOverlay().mergedWith(writes.filter(({ record }) => !isLeftOut(record)), additions.filter(({ record }) => !isLeftOut(record)))
}
