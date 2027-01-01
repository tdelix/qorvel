import { signal, type ReadonlySignal } from '@preact/signals'

const byName = signal(false)
/** Whether the channels of a group are looked at from A to Z here, which changes nothing of the order that the TV has. */
export const isOrderedByName: ReadonlySignal<boolean> = byName
export const orderByName = (isByName: boolean): void => void (byName.value = isByName)

const inGroups = signal(false)
/** Whether what was hidden is looked at by group, the last one that was hidden coming first otherwise. */
export const isHiddenByGroup: ReadonlySignal<boolean> = inGroups
export const orderHidden = (isByGroup: boolean): void => void (inGroups.value = isByGroup)
