import type { RemoteSetting } from './shared/shared.mjs'

/** The file of a remote, as the TV exports and imports it (RemoteMappingFile). */
export type RemoteFile = {
  format: 1
  overrides: { context: string; key: number; gesture: string; action: string }[]
  global: { key: number; gesture: string; action: string }[]
}

/** The file that holds [settings]: those of one screen, then those of every screen. */
export const remoteFile = (settings: RemoteSetting[]): string => {
  const file: RemoteFile = { format: 1, overrides: [], global: [] }
  for (const { context, key, gesture, action } of settings) {
    if (context == null) file.global.push({ key, gesture, action })
    else file.overrides.push({ context, key, gesture, action })
  }
  return JSON.stringify(file)
}
